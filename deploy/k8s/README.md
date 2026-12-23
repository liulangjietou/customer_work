# Kubernetes 部署清单

多副本部署的最小可用清单。按序号顺序 apply 即可：

```bash
kubectl apply -f deploy/k8s/00-namespace.yaml
kubectl apply -f deploy/k8s/10-configmap.yaml
# 先按下方说明改好真实密钥再 apply
kubectl apply -f deploy/k8s/20-secret.example.yaml
kubectl apply -f deploy/k8s/30-app-server.yaml
kubectl apply -f deploy/k8s/40-admin-server.yaml
kubectl apply -f deploy/k8s/50-hpa.yaml
kubectl apply -f deploy/k8s/60-web.yaml
# 先换成自己的域名与 TLS 证书
kubectl apply -f deploy/k8s/70-ingress.yaml
```

构建四个镜像：

```bash
docker build -f Dockerfile -t customer-work/app-server:latest .
docker build -f Dockerfile.admin -t customer-work/admin-server:latest .
docker build -f Dockerfile.web --build-arg APP=customer-admin-web -t customer-work/admin-web:latest .
docker build -f Dockerfile.web --build-arg APP=customer-work-app -t customer-work/user-web:latest .
```

两个前端镜像自带反向代理：后台站点转发 `/api`（8082）与 `/ws/agent`（8080）；用户端只转发用户自己用到的接口与
`/ws/user`，坐席与运维接口不经过这个公网入口。后端地址由 `ADMIN_SERVER_URL` / `APP_SERVER_URL` 指定。

应用清单前必须把 `10-configmap.yaml` 中的 `CW_WS_URL=wss://REPLACE_ME/ws/agent` 换成后台站点的域名，例如
`wss://admin.example.com/ws/agent`。集群内 Service DNS 只能给 admin 后端访问，不能下发给集群外浏览器。

接入其它模型厂商时，把它的 host 同时加进 `CUSTOMER_WORK_MODEL_EGRESS_ALLOWED_HOSTS` 与
`ADMIN_MODEL_EGRESS_ALLOWED_HOSTS`。自助注册默认关闭，要开启先配好 `ADMIN_MAIL_*` 再把
`ADMIN_REGISTRATION_SELF_SERVICE` 设为 `true`。

**客服端镜像需要接入方补一个实现**：生产启动检查要求存在 `ApprovalExecutionHandler`（退款审批通过后真正调用
资金系统的那一步），仓库不提供默认实现，缺少时 app-server 会拒绝启动。请在接入工程里声明这个 Bean 后再构建镜像。

清单不包含 `customer-work-gateway`（入口转发由前端镜像与 Ingress 承担）和 `customer-channel`（渠道演示模块）。

## 多副本的前提（不做就等于没扩容）

单副本能跑不代表多副本正确。以下几项默认是进程内实现，`10-configmap.yaml` 里已全部切换，
**改成多副本前务必确认它们生效**，否则会出现"扩容后配额翻倍、同一会话历史被写坏"这类问题：

| 能力 | 进程内的后果 | 配置项 |
|---|---|---|
| 限流 | N 个副本各算各的，实际放行量是配置值的 N 倍 | `customer-work.distributed.counter-mode=redis` |
| 租户与主体配额 | 同上，token 额度被放大 N 倍 | 同上（与限流共用计数器） |
| 定时巡检 | 每个副本各跑一遍，超时告警与自动流转重复执行 | `customer-work.distributed.scheduler-lease-enabled=true` |
| 会话串行锁 | 同一会话的并发请求落到不同副本，对话历史交叉覆盖 | `customer-work.distributed.session-lock-mode=redis` |
| 实时消息 | 坐席与用户连在不同副本时，回复、工单变更和待办提醒都送不到 | `customer-work.distributed.ws-downstream-mode=redis` |

Redis 短暂不可用时实时消息会中断，恢复后服务端通知客户端按已保存的记录补拉，不需要用户刷新页面。
`customerwork_ws_broadcast_subscribed` 为 0 表示该副本收不到其他副本的消息。

环境变量名要把配置项里的连字符也写成下划线（`counter-mode` → `COUNTER_MODE`）。写成 `COUNTERMODE` 不会报错，
只会静默沿用默认值；`ProductionReadinessValidatorTest` 会核对清单里的变量名与启动检查所需的配置是否齐全。

会话锁切到 Redis 后，网关不再需要按会话做 sticky 路由——这正是能水平扩缩容的前提。

## 运行时配置的发布地址

后台按租户发布到 `<dataId>-tenant-<租户码>`，客服端只订阅自己租户的那一个键。清单示例服务于 `default` 租户，
因此 `NACOS_TENANT_CODE` 与 `ADMIN_RUNTIME_PUBLISH_ACK_IDENTITIES` 里的租户都是 `default`，两处必须一起改；
namespace 与 group 也要两端相同。不一致时没有任何报错，只会看到发布任务一直停在部分确认。
`RuntimePublishManifestContractTest` 会按清单核对两端地址。

## 依赖的外部服务

清单只覆盖应用本身。MySQL / Redis / MinIO / Nacos / XXL-JOB 按各自的运维方式部署（云托管或独立 StatefulSet），
在 `10-configmap.yaml` 与 `20-secret.example.yaml` 里填地址与凭据。

## 密钥

`20-secret.example.yaml` 是**模板**，不要直接把真实密钥提交进仓库。生产建议用
外部密钥管理（External Secrets Operator / Vault / 云厂商 KMS）注入，或至少：

```bash
kubectl create secret generic customer-work-secret -n customer-work \
  --from-literal=DASHSCOPE_API_KEY='真实值' \
  --from-literal=MYSQL_PASSWORD='真实值' \
  --from-literal=REDIS_PASSWORD='真实值' \
  --from-literal=NACOS_PASSWORD='真实值' \
  --from-literal=AUTH_KEY_ID='partner-primary' \
  --from-literal=AUTH_KEY_HASH='原始 API Key 的 64 位 SHA-256 小写摘要' \
  --from-literal=AUTH_KEY_TENANT_ID='default' \
  --from-literal=AUTH_KEY_SCOPES='*' \
  --from-literal=AUTH_KEY_EPOCH='1' \
  --from-literal=CW_USER_JWT_SECRET='真实值' \
  --from-literal=CW_AGENT_WS_SECRET='真实值' \
  --from-literal=MINIO_ACCESS_KEY='真实值' \
  --from-literal=MINIO_SECRET_KEY='真实值' \
  --from-literal=SPRING_APPLICATION_JSON='{"customer-work":{"security":{"approval-auth":{"operators":{"审批token":"操作员姓名"}}}},"admin":{"open-api":{"tenant-tokens":{"开放API令牌":"租户编码"}}}}' \
  --from-literal=ADMIN_AES_SECRET_KEY='真实值' \
  --from-literal=ADMIN_MYSQL_PASSWORD='真实值' \
  --from-literal=ADMIN_REDIS_PASSWORD='真实值' \
  --from-literal=ADMIN_CUSTOMER_WORK_API_KEY_ID='与 AUTH_KEY_ID 相同' \
  --from-literal=ADMIN_CUSTOMER_WORK_API_KEY='与 8080 鉴权配置一致的真实值' \
  --from-literal=CW_RUNTIME_CONFIG_ACK_TOKEN_0='app-0 ACK 专用高强度令牌' \
  --from-literal=CW_RUNTIME_CONFIG_ACK_TOKEN_1='app-1 ACK 专用高强度令牌' \
  --from-literal=ADMIN_RUNTIME_PUBLISH_ACK_IDENTITIES='default|customer-work-app-0|app-0 ACK 令牌,default|customer-work-app-1|app-1 ACK 令牌' \
  --from-literal=ADMIN_RUNTIME_PUBLISH_SIGNING_SECRET='运行时配置 HMAC 密钥' \
  --from-literal=CW_RUNTIME_CONFIG_SIGNING_SECRET='与发布端相同的运行时配置 HMAC 密钥' \
  --from-literal=ADMIN_OPEN_API_TOKEN='独立的 admin Open API 令牌' \
  --from-literal=ADMIN_RUNTIME_PUBLISH_NACOS_PASSWORD='与 Nacos 密码相同' \
  --from-literal=CUSTOMER_WORK_CONFIG_AES_KEY='与 ADMIN_AES_SECRET_KEY 相同' \
  --from-literal=CW_NOTIFICATION_AUTH_TOKEN='通知网关 Bearer 令牌'
```

摘要可用 `printf %s "$RAW_API_KEY" | shasum -a 256` 生成；8080 不接收明文配置。调用方保管原始值，
请求同时发送 `X-API-Key-Id: partner-primary` 与 `X-API-Key: <原始值>`。多版本轮换、到期时间和
`minimum-epochs` 请通过挂载的 Secret yml 或 `SPRING_APPLICATION_JSON` 下发，先并存新旧 epoch，
确认流量切换后再提高最小 epoch 撤销旧凭据。

`prod` profile 会在启动时执行硬门禁：上面的 API Key、JWT、坐席密钥、审批操作员映射、MinIO 凭据，
运行时配置 ACK、通知 Webhook，以及 MySQL/Redis/Flyway/技能库配置任一缺失，Pod 都不会进入 Ready。模板中的 `REPLACE_ME` 只是占位符，
不能用于真实环境。

app 使用 StatefulSet 固定为 `customer-work-app-0/1`。initContainer 根据序号只写入本实例的
`runtime-config-instance-id` 与 ACK token，admin 则在任务入队时把这两个目标冻结。当前 HPA 上限因此固定为 2；
扩容前必须先增加新序号的独立 token、`ADMIN_RUNTIME_PUBLISH_ACK_IDENTITIES` 和 initContainer 映射，再提高上限，
否则新实例无法可靠回执，旧发布任务的完成条件也不应被事后改变。

## HPA 的伸缩依据

默认按 CPU 70% / 内存 80% 伸缩。对话服务的实际瓶颈通常是**等待模型响应**而非 CPU——
真正贴合负载的指标是并发请求数或队列深度，那需要 Prometheus Adapter 提供自定义指标
（`50-hpa.yaml` 末尾附了示例，装了 adapter 再启用）。CPU/内存只是在没有 adapter 时的兜底依据。

## 滚动发布与优雅停机

`terminationGracePeriodSeconds` 与应用的 `customer-work.runtime.shutdown-timeout-seconds`（默认 30）
需要匹配：K8s 的宽限期必须**大于**应用自身的停机超时，否则正在处理的对话会被 SIGKILL 打断。
当前设为 45 秒，改应用配置时记得同步这里。
