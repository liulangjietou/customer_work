# customer-work · 基于 AgentScope Java 的企业级智能客服与 Agent 平台

[![CI](https://github.com/liulangjietou/customer_work/actions/workflows/ci.yml/badge.svg)](https://github.com/liulangjietou/customer_work/actions/workflows/ci.yml)
[![Release](https://img.shields.io/github/v/release/liulangjietou/customer_work)](https://github.com/liulangjietou/customer_work/releases)
[![License](https://img.shields.io/badge/License-Apache_2.0-blue.svg)](LICENSE)
[![Java](https://img.shields.io/badge/Java-17%2B-orange.svg)](docs/新人必读.md)
[![AgentScope](https://img.shields.io/badge/AgentScope-2.0.5-green.svg)](https://github.com/agentscope-ai/agentscope-java)
[![Spring Boot](https://img.shields.io/badge/Spring_Boot-3.2.5-6DB33F.svg)](https://spring.io/projects/spring-boot)
[![MyBatis-Plus](https://img.shields.io/badge/MyBatis--Plus-3.5.17-0F766E.svg)](https://baomidou.com)
[![Sa-Token](https://img.shields.io/badge/Sa--Token-1.39.0-FF5C5C.svg)](https://sa-token.cc)
[![Vue](https://img.shields.io/badge/Vue-3-41B883.svg)](https://vuejs.org)
[![Element Plus](https://img.shields.io/badge/Element_Plus-2-409EFF.svg)](https://element-plus.org)
[![Vant](https://img.shields.io/badge/Vant-4-1989FA.svg)](https://vant-ui.github.io)
[![MySQL](https://img.shields.io/badge/MySQL-8.0-4479A1.svg)](docker-compose.yml)
[![Redis](https://img.shields.io/badge/Redis-7-D82C20.svg)](docker-compose.yml)
[![MinIO](https://img.shields.io/badge/MinIO-对象存储-C72E49.svg)](docker-compose.yml)
[![Nacos](https://img.shields.io/badge/Nacos-2.3.2-21C1B9.svg)](docker-compose.yml)
[![XXL-JOB](https://img.shields.io/badge/XXL--JOB-3.3.2-5A7D9A.svg)](docker-compose.yml)
[![PaddleOCR](https://img.shields.io/badge/PaddleOCR-3.0-0064C8.svg)](docker/paddleocr/docker-compose.yml)
[![OpenTelemetry](https://img.shields.io/badge/OpenTelemetry-1.61.0-F5A800.svg)](https://opentelemetry.io)

> 🚀 **第一次使用**：[快速开始](#五快速开始) → [新人必读](docs/新人必读.md)<br>
> 📚 **查功能、配置和接口**：[功能与配置全量参考](docs/功能与配置全量参考.md) ·
> [生产接口使用手册](docs/生产接口使用手册.md) · [部署手册](docs/部署手册.md)<br>
> 🛡️ **评估生产边界**：[企业级 AI 智能体能力与运维边界](docs/企业级AI智能体能力与运维边界.md)

## 作品演示

[![作品演示](https://github.com/user-attachments/assets/75a324d7-4e2e-4383-b049-c3cfc7802ee5)](https://www.bilibili.com/video/BV1nhes6ZEZa/)

## 开源贡献

![RichardFyoung（liulangjietou）的 AgentScope Java 开源贡献，包括 #4544 图文消息、#4532 Quartz 调度、#4458 AgentRun 沙箱和 #2546 HITL 人工审批](docs/assets/agentscope-contributor.png)

[AgentScope Java](https://github.com/agentscope-ai/agentscope-java) 已将我提交的 [4 个 PR](https://github.com/agentscope-ai/agentscope-java/pulls?q=is%3Apr+author%3Aliulangjietou+is%3Amerged) 合并到 `main` 分支。

- **图文消息** · [#4544](https://github.com/agentscope-ai/agentscope-java/pull/4544) · 2026-12-07<br>
  Chat Completions 支持用 `content` 数组传入文本和 Base64 图片，默认禁用远程图片链接。
- **Quartz 调度** · [#4532](https://github.com/agentscope-ai/agentscope-java/pull/4532) · 2026-12-02<br>
  调度器或 Agent 任务未注册时，Quartz 会报告执行异常，避免误报成功，同时保留后续调度。
- **AgentRun 沙箱** · [#4458](https://github.com/agentscope-ai/agentscope-java/pull/4458) · 2026-12-01<br>
  当响应顶层缺少状态时，改从 `data` 对象读取 `status` 或 `state`，避免沙箱已经就绪却仍轮询到超时。
- **HITL 人工审批** · [#2546](https://github.com/agentscope-ai/agentscope-java/pull/2546) · 2026-09-21<br>
  人工拒绝工具调用时，框架会发出工具结果事件，并将自定义拒绝原因传回模型。

## 导航

- [项目定位](#一项目定位)
- [模块与运行边界](#二模块与运行边界)
- [架构图与核心流程](#三架构图与核心流程)
- [能力地图](#四能力地图)
- [快速开始](#五快速开始)
- [Roadmap](#六roadmap)
- [文档地图](#七文档地图)
- [重要边界](#八重要边界)

## 一、项目定位

customer-work 把典型客服流程落成一套可运行的 Java Agent 系统：从接入与身份校验、会话恢复、知识与工具调用，
到退款审批、转人工工单、CSAT，再到模型发布、评测门禁、FinOps、SLO 与多租户治理。它既能作为可运行的
客服产品参考实现，也能只引入 `customer-work-starter`，把 Agent 基础设施嵌入已有 Spring Boot 应用；
默认启动成功不等于已经完成真实业务、身份、数据主权与生产环境集成。

- **技术基线**：项目版本 `2.4.0`，JDK 17、Spring Boot 3.2.5、AgentScope Java 2.0.5；默认模型为
  阿里云百炼，同时已接入 OpenAI、Anthropic、Gemini 与 Ollama 模型扩展。
- **两套产品面**：用户侧客服系统（H5 / HTTP / SSE / WebSocket / 工单）与运营控制台（模型、Agent、MCP、
  渠道、评测、发布、账单、工单与 AI 编码助手）。
- **可替换业务后端**：工具 Schema 与业务实现分离，订单、售后、知识、商品、会员、投诉等能力通过
  `tool.backend.*` SPI 接入真实系统；用法见[全量参考 §6.9](docs/功能与配置全量参考.md)。
- **SaaS 与治理**：共享库 `tenant_id` 行级隔离、角色数据范围、主体/租户配额、配置版本、灰度发布、
  访问 epoch 撤权、ModelOps / EvalOps / FinOps 与审计链路均已有代码和自动化测试。
- **默认值有明确边界**：客服端租户隔离默认关闭，后台租户隔离与数据范围默认开启；starter 的语义缓存默认关闭，
  示例 app 已显式开启；Nacos 热更新、OTel、合成健康巡检仍需显式配置。默认关闭不等于未实现。

### 1.1 成熟度口径

| 标记 | 含义 |
|---|---|
| ✅ 已交付 | 源码、接口/迁移契约和自动化测试均已落地 |
| 🟡 可选能力 | 已实现，但默认关闭或需要 MySQL、Redis、Nacos、模型凭据等外部条件 |
| 🧪 有限实现 | 主链路可用，但存在文档明确列出的能力或生产边界 |
| ⏳ 规划中 | 当前没有可直接启用的完整实现，Roadmap 只描述目标与验收出口 |

> “企业级 / 生产级”描述的是代码中的治理目标与交付能力，不代表任意部署已经自动通过生产验收。
> 目标集群的 Nacos 往返与多 Pod ACK、生产模型凭据、网络出站策略和浏览器端到端验证仍需在目标环境留证。

### 1.2 核心术语

| 术语 | 本项目中的含义 |
|---|---|
| 主体（subject） | 已验签用户、匿名 IP、API Key 或后台用户，是配额、记忆与审计的身份边界 |
| access epoch | 租户 / 用户访问版本号；冻结、退租或撤权时递增，让旧 JWT / WebSocket 快照失效 |
| fencing | 发布 Worker 的单调令牌；旧 Worker 即使恢复，也不能覆盖新 Worker 已发布的配置 |
| contentHash / 缓存代际 | 配置内容指纹及其对应缓存版本，用来拒绝错配 ACK 和旧请求回写 |
| Outbox | 业务事务内先落事件，再异步至少一次投递；消费者必须按稳定事件 ID 幂等 |
| SecretRef | 只保存凭据引用和版本，不在业务表、接口或配置载荷中回显明文 |
| AG-UI / A2A | 前者是 Agent 与 UI 的事件协议；后者是 Agent 之间的发现与调用协议，两者不等同于模型 API |

## 二、模块与运行边界

| 模块 | 默认端口 | 职责 | 主要依赖 |
|---|---:|---|---|
| `customer-work-starter` | — | 可复用 Agent 基础设施：模型、会话、记忆、RAG、工具 SPI、治理中间件、审批与工单 | AgentScope Java、Spring Boot AutoConfiguration |
| `customer-work-app-server` | 8080 | 客服运行面：HTTP / SSE / WebSocket、用户工单与健康检查 | `customer-work-starter`、MySQL；Redis / 对象存储按能力启用 |
| `customer-channel` | 8081 | 协议与渠道适配：chat-completions、AG-UI、Studio、钉钉 / 飞书 / 企业微信；另含钉钉与微信公众号生产接入 | `customer-work-starter`、渠道连接器 |
| `customer-tools` | — | [SFTP 文件管理](docs/SFTP文件管理.md)，供 Admin 集成的独立 Java 模块 | JSch、Apache POI |
| `customer-admin-server` | 8082 | 运营控制面：模型、Agent、MCP、评测、发布、账单、坐席工作台与 AI 编码助手；可选只读 Git 仓库检索 MCP 端点（`admin.gittools.enabled`，默认关闭） | `customer-work-starter`、`customer-tools`、独立 `customer_admin` 库 |
| `customer-work-gateway` | 8888 | 可选统一入口，通过 Nacos 发现并路由 app / admin | Spring Cloud Gateway、Nacos |
| `customer-admin-web` | 5174 | Vue 3 运营后台 | 8082 API |
| `customer-work-app` | 5175 | Vue 3 用户 H5：登录、聊天、工单、CSAT | 8080 API / WebSocket |

```mermaid
flowchart LR
    subgraph CLIENT["客户端与渠道"]
        H5["用户 H5 · 5175"]
        OPEN["HTTP / SSE 调用方"]
        IM["IM 渠道"]
        ADMINWEB["运营后台 · 5174"]
    end

    subgraph RUNTIME["运行面"]
        GW["可选网关 · 8888"]
        APP["app-server · 8080"]
        CHANNEL["channel · 8081"]
        STARTER["starter<br/>Agent 基础设施"]
    end

    subgraph CONTROL["控制面"]
        ADMIN["admin-server · 8082"]
    end

    subgraph STATE["状态与配置"]
        CWDB[("agent_scope_customer_work<br/>业务表")]
        ADMINDB[("customer_admin<br/>管理表")]
        REDIS[("Redis")]
        MINIO[("MinIO")]
        NACOS[("Nacos")]
    end

    H5 --> APP
    OPEN --> GW --> APP
    IM --> CHANNEL
    ADMINWEB --> ADMIN
    APP --> STARTER
    CHANNEL --> STARTER
    ADMIN --> STARTER
    APP --> CWDB & REDIS & MINIO
    GW -. "可选 admin 路由" .-> ADMIN
    ADMIN --> ADMINDB
    ADMIN -. "CustomerWorkFacade 受控访问" .-> CWDB
    ADMIN --> NACOS
    NACOS -. "租户专属运行时配置" .-> APP
```

- 根目录 `docker-compose.yml` 只编排 app-server 与 Redis、MySQL、MinIO、Nacos、XXL-JOB、PaddleOCR，
  **不包含** admin-server、channel、gateway、两个前端和监控栈。
- app 业务表与 admin 管理表分库治理；admin 对业务库的跨边界访问必须经 `CustomerWorkFacade`，不能直接复用管理库 Mapper。
- Nacos 热更新默认关闭，且是“控制面发布、运行面消费”的单向配置链；租户配置缺失时保留最后安全值，不跨租户回退。
- [deploy/k8s/](deploy/k8s/README.md) 只提供 app / admin 的工作负载、Service、HPA、PDB 和探针，基础设施、Ingress、
  网关与前端需由部署环境另行提供。

应用默认暴露 Prometheus 指标；显式开启 OTel 后可导出 agent / model / tool / HTTP span。
[独立监控栈](docker/observability/README.md) 提供 Prometheus、Grafana、Alertmanager、Tempo 与钉钉告警，
启动前需先运行业务服务并配置监控栈自己的 `.env`。详细配置见
[全量参考 §6.13c](docs/功能与配置全量参考.md#613c-otel-链路追踪最后一公里)。

## 三、架构图与核心流程

### 3.1 企业智能客服与 Agent 平台全景架构

[![customer-work 全景架构：触点与输入、接入与上下文、Agent 运行、受控执行、运营控制及反馈闭环](docs/assets/architecture-overview.png)](docs/assets/architecture-overview.svg)

[查看可编辑 SVG](docs/assets/architecture-overview.svg) · [查看高清 PNG（4096 × 3072）](docs/assets/architecture-overview.png)

图示按 `2026-09-16` 的 `efc2f159` 源码快照绘制。蓝色箭头表示请求与调用，橙色表示运行配置，绿色表示
结果与反馈；虚线框表示可选能力或独立入口。五栏按职责组织，具体入口之间的依赖关系见上一节模块图。

- **运行面**：H5 / HTTP / SSE 对话通过 `ChatTurnService` 复用单一客服 `ReActAgent`；`/consult` 多 Agent、
  Harness、渠道和网关分别按入口或配置启用。
- **受控执行**：Agent 经 Toolkit、业务后端 SPI 或 MCP 调用工具；退款申请先经人工决策，再交已配置的执行器。
  审批状态与执行状态分别记录，真实支付仍需对接业务系统。
- **控制与反馈**：控制面管理模型、Agent、知识和工具资产，经发布门禁与 Nacos 下发运行配置，实例 ACK 汇总生效状态；
  消息证据、工单事件、CSAT、Badcase 与知识候选进入运营改进流程。
- **数据与部署**：MySQL 业务库 / 管理库、Redis、MinIO、Nacos 与 XXL-JOB 各负其责；根 Compose、独立监控栈和
  Kubernetes 清单的覆盖范围见上节，生产启用条件见[部署手册](docs/部署手册.md)。

图中关键实现：[`ChatTurnService`](customer-work-starter/src/main/java/com/richard/fyoung/customerwork/core/service/ChatTurnService.java)、
[`CustomerServiceAgentFactory`](customer-work-starter/src/main/java/com/richard/fyoung/customerwork/core/agent/CustomerServiceAgentFactory.java)、
[`AgentGovernanceAssembler`](customer-work-starter/src/main/java/com/richard/fyoung/customerwork/core/agent/AgentGovernanceAssembler.java)、
[`PendingApprovalService`](customer-work-starter/src/main/java/com/richard/fyoung/customerwork/capability/approval/PendingApprovalService.java)、
[`RuntimePublishWorker`](customer-admin-server/src/main/java/com/richard/fyoung/customeradmin/aiconfig/channel/publish/RuntimePublishWorker.java)。

<details>
<summary>维护图源与导出 PNG</summary>

SVG 保留可编辑文字、分组、节点与连线，不嵌入位图或外部资源。修改 SVG 后，使用 librsvg 的 `rsvg-convert`
重新生成 PNG；导出环境需安装中文字体（例如 Hiragino Sans GB、Noto Sans CJK SC 或 Microsoft YaHei）。

```bash
rsvg-convert --width 4096 --height 3072 \
  --output docs/assets/architecture-overview.png docs/assets/architecture-overview.svg
```

两份图稿一并更新，并检查中文缺字、文字越界、连线和源码边界。

</details>

### 3.2 H5 对话、转人工与 CSAT 闭环

H5 的逐消息主链路是单一客服 `ReActAgent`。多 Agent 编排是独立能力，不在 WebSocket 每条消息中隐式执行。

```mermaid
flowchart TD
    H5["H5 Chat.vue"] -->|"创建会话"| SESSION["POST /api/customer/user/sessions<br/>创建 AI_SERVING 工单"]
    H5 -->|"WS /ws/user?token=JWT"| UWS["UserChatWebSocketHandler<br/>JWT、租户、accessEpoch 校验"]
    UWS -->|"chat 帧"| DISPATCH["ChatDispatchService<br/>归属校验、主体配额、用户消息落库"]

    DISPATCH --> KEYWORD{"命中转人工关键词？"}
    KEYWORD -->|是| HANDOFF["TicketService.requestHandoff<br/>AI_SERVING → WAITING_AGENT"]
    KEYWORD -->|否| STATUS{"工单状态"}
    STATUS -->|AI_SERVING| TURN["ChatTurnService.stream<br/>统一对话编排"]
    TURN --> CHAT["CustomerServiceService.chatStream"]
    STATUS -->|PROCESSING / ON_HOLD| AGENTWS["转发给已受理坐席 /ws/agent"]
    STATUS -->|WAITING_AGENT / WAITING_CONFIRM| NOTICE["返回排队或待确认提示"]

    CHAT --> CACHE{"语义缓存命中？<br/>安全意图 + 租户分区 + 配置代际"}
    CACHE -->|命中| REFILTER["缓存答案切片<br/>重新执行出站敏感词过滤"]
    CACHE -->|未命中| FACTORY["CustomerServiceAgentFactory<br/>构建主 ReActAgent"]
    FACTORY --> GOV["AgentGovernanceAssembler<br/>审计、脱敏、敏感词、配额、租户"]
    GOV --> CAP["模型 + RAG + 业务工具 + MCP + Skill"]
    CAP -->|transferToHuman| HANDOFF
    CAP --> DELTA["过滤后的增量文本"]
    DELTA -->|chat_chunk| H5
    DELTA --> CACHEWRITE["仅正常完成后<br/>缓存用户实际看到的完整答案"]
    REFILTER -->|chat_chunk| H5
    REFILTER --> DONE["ChatTurnFinalizer 保存答复、引用与计划<br/>chat_done 返回真实 messageId"]
    CACHEWRITE --> DONE
    DONE --> H5

    HANDOFF --> EVENT["工单状态机 + 事务 Outbox"]
    EVENT --> H5
    EVENT --> SEAT["坐席工作台"]
    SEAT -->|"接单、挂起、转派、解决、关闭"| EVENT
    EVENT --> TERMINAL{"进入 RESOLVED / CLOSED？"}
    TERMINAL -->|是| CSAT["幂等创建 CSAT 邀请<br/>H5 提交 1~5 分"]
    CSAT --> H5
```

缓存查找发生在主 Agent 中间件之前：命中时不会再次跑入站 `SensitiveWordMiddleware`，但会执行专门的
出站敏感词过滤；未命中才进入完整 Agent 治理链。关键实现：
[`ChatDispatchService`](customer-work-app-server/src/main/java/com/richard/fyoung/customerworkapp/chat/ChatDispatchService.java)、
[`ChatTurnService`](customer-work-starter/src/main/java/com/richard/fyoung/customerwork/core/service/ChatTurnService.java)、
[`CustomerServiceService`](customer-work-starter/src/main/java/com/richard/fyoung/customerwork/core/service/CustomerServiceService.java)、
[`CsatTicketInviteListener`](customer-work-starter/src/main/java/com/richard/fyoung/customerwork/capability/csat/CsatTicketInviteListener.java)。

### 3.3 HTTP 与多 Agent 编排边界

```mermaid
flowchart LR
    H5["H5 实时聊天"] --> WS["/ws/user"] --> TURN["ChatTurnService.stream"] --> MAIN["CustomerServiceService.chatStream"] --> SINGLE["单一客服 ReActAgent"]

    CALLER["服务接入方"] --> CHAT["POST /api/customer/chat"]
    CALLER --> SSE["POST /api/customer/chat/stream"]
    CALLER --> INTENT["POST /api/customer/intent"]
    CALLER --> CONSULT["POST /api/customer/consult"]
    CHAT --> TURN
    SSE --> TURN
    INTENT --> CLASSIFIER["一次性结构化意图分类 Agent"]

    CONSULT --> MAS["MultiAgentOrchestrator.consult"]
    MAS --> MODE{"sequential 模式？"}
    MODE -->|是| SEQ["订单 → 售后 → 知识专家串行细化"]
    MODE -->|否| FAST{"零模型规则能唯一命中？"}
    FAST -->|是| EXPERTS["映射专家子集"]
    FAST -->|否| ROUTER["RouterAgent LLM 分诊"] --> EXPERTS
    EXPERTS --> FANOUT["受 maxConcurrency 限制的专家 fanout"]
    FANOUT --> REDUCE{"多专家且启用 reduce？"}
    REDUCE -->|是| REDUCER["ReducerAgent 去重、消歧、统一口径"]
    REDUCE -->|否| JOIN["返回单专家或拼接结果"]
```

`/ws/user` 不调用 `/consult` 或 `/intent`。语义缓存只复用 `fastRouteIntent()` 的纯规则结果判断可缓存意图，
不会触发 RouterAgent、专家 fanout 或 ReducerAgent。接口入口见
[`CustomerServiceController`](customer-work-app-server/src/main/java/com/richard/fyoung/customerworkapp/controller/CustomerServiceController.java)。

### 3.4 运行时配置发布、热更新与 ACK

```mermaid
flowchart LR
    subgraph ADMIN["admin-server 控制面"]
        CHANGE["模型 / Agent / 路由 / 渠道变更<br/>或手动 republish"] --> TASK["同业务事务写入 PENDING 发布任务"]
        TASK --> WORKER["RuntimePublishWorker<br/>扫描并 CAS 抢租约"]
        WORKER --> PREPARE["读取权威资产<br/>连通性探测、revision、contentHash"]
        PREPARE --> GATE{"EvalReleaseGate 通过？"}
        GATE -->|否| BLOCK["GATE_BLOCKED"]
        GATE -->|是| FENCE["行锁 fencing<br/>阻止旧 Worker 越权发布"]
        FENCE -->|失败| RETRY["指数退避，耗尽后 FAILED"] --> WORKER
        FENCE -->|成功| PUBLISHED["Nacos 接收配置<br/>任务标记 PUBLISHED"]
    end

    PUBLISHED --> NACOS["租户专属 Nacos dataId"]

    subgraph APP["app-server 运行面"]
        NACOS --> LISTENER["启动拉取 + Listener + 订阅重试"]
        LISTENER --> VALIDATE["JSON、HMAC / contentHash 验证<br/>随后解密密钥与 headersCipher"]
        VALIDATE --> APPLY{"候选配置可应用？"}
        APPLY -->|否| KEEP["保留最后安全配置<br/>回滚缓存代际"]
        APPLY -->|是| SWAP["原子替换模型 / Prompt / MCP / maxIters<br/>刷新热 Agent"]
        KEEP --> REJECTED["REJECTED ACK"]
        SWAP --> APPLIED["APPLIED ACK"]
    end

    REJECTED --> OUTBOX["ACK Outbox"]
    APPLIED --> OUTBOX
    OUTBOX --> ACKAPI["POST /api/open/runtime-config/acks"]
    ACKAPI --> AGG["按发布时冻结的实例集合聚合<br/>APPLIED / PARTIAL / FAILED"]
```

- admin 与 app 两侧开关默认均为 `false`；namespace、group、base dataId 与 AES 密钥必须成对配置。
- 多租户实例必须指定 `NACOS_TENANT_CODE`；专属配置缺失或删除时保留旧值，不回退主 dataId。
- `PUBLISHED` 只表示 Nacos 已接受配置；发布任务入队时会冻结目标实例清单，集合外 ACK 被拒绝，只有冻结集合
  全部返回 `APPLIED` 才算整批生效。回滚通过 maker-checker 审批后重新发布旧快照完成，不删除历史版本。
- 模型密钥与 MCP headers 都只以密文进入配置载荷；消费端先校验 HMAC-SHA256、`contentHash` 与 keyId，
  再解密并构造候选运行态。签名 key 支持滚动轮换窗口。
- 发布器组装主模型、兜底 / 路由策略、系统提示词、MCP、在线实验、`maxIters`、采样参数（temperature / maxTokens / topP）
  与模型重试；留空的项回到客服端部署基线。流式开关由调用入口决定，不从后台下发。
- 「发布 → 两实例应用 → ACK → 回滚」及单实例故障、旧 Worker、跨租户、密钥不一致、内容篡改由
  `RuntimePublishNacosDrillTest` 在真实 Nacos 与 MySQL 上演练，CI 每次都跑；实例同在一个 JVM，不覆盖容器网络与滚动发布。

### 3.5 退款人工审批闭环（申请 → 人工决策 → 执行状态）

`submitRefund` 登记退款申请与待审单；人工放行后，`PendingApprovalService` 取得执行租约，再调用
已配置的 `ApprovalExecutionHandler`。审批通过与资金执行分别留存，失败进入执行重试；真实打款需接入业务支付系统
（详见 [全量参考 §6.11](docs/功能与配置全量参考.md)）。

```mermaid
sequenceDiagram
    autonumber
    participant U as 用户
    participant A as ReActAgent
    participant P as PendingApprovalService / ApprovalStore
    participant S as 坐席 / 管理员
    participant E as ApprovalExecutionHandler（业务系统实现）

    U->>A: 我要退款 500 元
    A->>P: submitRefund 不直接打款，登记待审单（挂起）
    A-->>U: 已提交人工审批（返回审批单号）
    S->>P: 查看待审列表 GET /api/customer/approvals
    alt 放行 approve
        P->>P: 记录 APPROVED，取得执行租约
        P->>E: 执行批准动作（幂等键 + fencingToken）
        alt 执行成功
            E-->>P: 完成，记录 EXECUTED
        else 执行失败
            E-->>P: 记录 EXECUTE_FAILED，供重试与告警
        end
    else 拒绝 deny
        P->>P: 终态 DENIED（决策幂等，重复决策返回 409）
    else 审批超时
        P->>P: 超时巡检按配置处置：升级转人工 / 自动拒绝
    end
```

### 3.6 用户工单 7 态状态机（AI 自助 ↔ 人工坐席全生命周期）

状态名与代码 `TicketStatus` 枚举一一对应，非法流转 fast-fail：

```mermaid
stateDiagram-v2
    [*] --> AI_SERVING : 创建工单
    AI_SERVING --> WAITING_AGENT : transferToHuman 转人工排队
    WAITING_AGENT --> AI_SERVING : 取消转人工
    WAITING_AGENT --> PROCESSING : 坐席接单 claim
    PROCESSING --> ON_HOLD : 挂起（等用户补材料）
    ON_HOLD --> PROCESSING : 恢复处理
    PROCESSING --> WAITING_AGENT : 转回工单池
    ON_HOLD --> WAITING_AGENT : 转回工单池
    PROCESSING --> WAITING_CONFIRM : 处理完毕待确认
    WAITING_CONFIRM --> RESOLVED : 用户确认解决
    WAITING_CONFIRM --> PROCESSING : 用户不认可，退回
    WAITING_CONFIRM --> CLOSED : 用户直接关闭
    RESOLVED --> CLOSED : 结案
    AI_SERVING --> CLOSED : AI 已解决，直接关闭
    RESOLVED --> WAITING_AGENT : reopen 回人工队列
    CLOSED --> WAITING_AGENT : reopen 回人工队列
    RESOLVED --> AI_SERVING : reopenToAi 回 AI
    CLOSED --> AI_SERVING : reopenToAi 回 AI

    note right of CLOSED
        forceClose 可把任意非 CLOSED 状态强制关闭；
        CLOSED 仍允许显式 reopen / reopenToAi
    end note
```

## 四、能力地图

配置项、接口示例与测试入口见 [功能与配置全量参考](docs/功能与配置全量参考.md)；这里同时标明当前边界，
避免把“已有代码”误读成“目标环境已经验收”。

| 能力域 | 状态 | 已有能力 | 当前边界 |
|---|:---:|---|---|
| 对话与编排 | ✅ | 同步 / SSE / WS、结构化意图、AG-UI、单 Agent 主链路、独立多 Agent 快慢路由 / fanout / reduce | H5 不逐消息调用多 Agent |
| 模型与路由 | 🟡 | 百炼、OpenAI、Anthropic、Gemini、Ollama；重试、兜底、模型资产、连续失败/恢复阈值、冷却、人工 override、动态健康路由 overlay、不可变路由、主体 / 租户配额 | 没有“成本熔断器”；持续探测会产生真实调用费用，厂商凭据与可用性仍需环境验收 |
| 会话与记忆 | 🧪 | memory / json / Redis / MySQL 会话，按“租户 + 已验签主体 + Agent”隔离长期记忆，授权、查看、导出、删除、保留清理与 FactLog | 生产隐私闭环以 JDBC 为基线；外部记忆适配器尚未全部满足同等删除 / 导出契约 |
| 知识与 Skill | 🧪 | 内存 / simple / 百炼 / Dify RAG；KnowledgeOps 文档源、增量/删除同步、checkpoint、lineage、ACL、新鲜度/质量门禁；KB/Skill 不可变版本与 Agent 冻结绑定 | 首个托管文档源适配器仅支持 PUSH，向量暂存 MySQL JSON 并在应用层排序；大规模语料仍应接入专用向量库 |
| 业务工具 | ✅ | 知识、订单、售后、导购、会员、投诉、转人工七域工具，`tool.backend.*` SPI 与 JDBC 实现 | 接真实业务系统时必须替换示例后端并保留租户 / 权限上下文 |
| 人机协作 | ✅ | 退款审批挂起、幂等决策、超时巡检、7 态工单、用户 / 坐席 WS、SLA、事务 Outbox、CSAT | 外部退款回调与企业坐席组织需按 SPI 对接 |
| MCP 与工具安全 | 🧪 | MCP / Higress / Studio 接入、DNS/重定向/stdio 出站约束、tool/Agent/渠道/主体授权、SecretRef、工具审计与审批 | 真实 KMS/Vault 与生产网络策略仍需目标环境接入验收 |
| 多租户 SaaS | 🧪 | 行级隔离、双视角数据权限、access epoch 撤权、租户 / 主体配额、T+1 账单、预算告警、退租归档与擦除回执 | 客服端隔离默认关闭；外部记忆与第三方平台内的数据不在擦除范围；敏感词租户分区仍在演进 |
| 配置发布 | 🟡 | 不可变版本、Eval gate、maker-checker、签名、冻结目标 ACK、租户灰度、fencing、重试与缓存代际失效 | 默认关闭；两实例真实 Nacos 演练已进 CI，目标集群的多 Pod 与密钥一致性仍需留证 |
| EvalOps / ModelOps / FinOps | 🧪 | 评测集 CRUD/导入导出/审核/命名版本/diff、KnowledgeGap/badcase 责任/SLA/制品/复评/可靠发布/线上 revision 效果闭环、双臂启动前离线评测、在线实验、Trace、安全 Replay、SLO 多副本周期评估/告警恢复/可靠通知、逐调用/会话精确成本、日账单对账与业务结果单位成本 | 线上改进结论要求达到最小 revision 曝光，低流量只报 `INCONCLUSIVE`；Replay 默认仅 MOCK；缺价、缺用量或混合币种只报告不完整，不伪造成本 |
| 渠道与 A2A | 🟡 | 多协议渠道适配；可信内网可显式开启直接 A2A 协议导出 | A2A 的 Nacos AI 注册发现未落地，直接导出默认关闭且不等于公网安全边界 |
| 后台与 AI 编码 | 🧪 | RBAC、模型 / Agent / MCP / Skill、渠道、工单、风控、任务、统计与开发工具；AI Coding P0~P2 及 P3-1 / P3-2 有限版本 | 完整暂停恢复、多 Agent 协作编程、远程沙箱、向量化增量索引仍在 Roadmap |

## 五、快速开始

### 5.1 环境要求

- JDK 17；Maven 3.9 推荐。
- Node.js 24 推荐；低于 24.15 时 `npm ci` 会对部分开发依赖给出版本警告。
- Docker Engine 与 `docker compose` v2 兼容 CLI。
- 真实百炼 `DASHSCOPE_API_KEY`；`.env` 只会被 Compose 自动读取，本地 Maven / IDE 启动仍需显式注入环境变量。

### 5.2 最小后端启动

```bash
# 1. app 默认将会话、工单、用户和运营数据写入 MySQL
docker compose up -d mysql

# 2. 在终端 A 注入真实模型密钥，构建并启动 app-server（进程会持续占用前台）
export DASHSCOPE_API_KEY=你的百炼密钥
mvn -pl customer-work-app-server -am -DskipTests package
java -jar customer-work-app-server/target/customer-work.jar

# 3. 另开终端 B 做依赖级健康检查；固定返回 OK 的 /api/customer/health 不能替代它
curl -fsS http://localhost:8080/actuator/health

# 4. 发一条 HTTP 单 Agent 消息；这不是 H5 JWT / WebSocket / 工单闭环验收
curl -fsS -X POST http://localhost:8080/api/customer/chat \
  -H "Content-Type: application/json" \
  -d '{"sessionId":"u1001","message":"帮我查一下订单 20260613001 的状态和物流"}'
```

成功时返回 HTTP 2xx，响应结构为
`{"sessionId":"u1001","reply":"...","messageId":"..."}`；完整 H5 登录、WebSocket、工单与 CSAT 烟测见 5.4。

开发环境可访问 [app Swagger](http://localhost:8080/swagger-ui.html)；`prod` profile 默认关闭 Swagger。
app 启动时会执行 starter 内置的 Flyway 迁移初始化业务表。默认本地配置把会话、语义缓存与主体等级落 JDBC，
分布式计数器仍为进程内实现，因此最小单实例路径不要求 Redis；MinIO / OCR 为惰性依赖，不上传附件时不阻断启动。

### 5.3 app-server 与基础设施 Compose 联调

```bash
cp .env.example .env
# 编辑 .env，将 DASHSCOPE_API_KEY 替换为真实值；不要提交 .env
docker compose up -d --build
docker compose ps
curl -fsS http://localhost:8080/actuator/health
docker compose logs --tail=200 app
```

根 Compose 首次使用空 MySQL 数据卷时创建业务、admin 与 XXL-JOB 三个数据库；initdb 脚本不会在已有数据卷重复执行。
业务表由 app Flyway 迁移，Compose **只创建 admin 数据库，不创建完整 admin 表结构**。首次构建 PaddleOCR 会下载模型且在
Apple Silicon 上经 `linux/amd64` 兼容层运行，耗时通常明显长于其他服务。
根 Compose 当前按默认库 `agent_scope_customer_work` 与 root 用户连库；若修改 `.env` 中的 `MYSQL_DATABASE` 或
`MYSQL_USERNAME`，还需同步扩展 app 的环境变量映射并创建普通用户，不能只改 `.env` 一侧。

已有数据卷若缺少 admin 库，不要删卷；先非破坏性建库，再按 5.4 用 dev profile 执行 admin Flyway：

```bash
docker compose exec mysql mysql -uroot -p \
  -e "CREATE DATABASE IF NOT EXISTS customer_admin CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;"
```

密码提示出现后输入 `.env` 中的 `MYSQL_ROOT_PASSWORD`；终端不会回显密码。

### 5.4 可选 admin 与前端

```bash
# admin：dev profile 才执行 admin Flyway；Compose Redis 的本地默认密码为 123456
docker compose up -d mysql redis minio
mvn -pl customer-admin-server -am -DskipTests package
SPRING_PROFILES_ACTIVE=dev ADMIN_REDIS_PASSWORD=123456 \
  java -jar customer-admin-server/target/customer-admin-server-*.jar

# 开发环境种子账号 admin/admin，首次登录强制改密
```

两个前端分别在独立终端运行：

```bash
cd customer-admin-web
npm ci
npm run dev         # 5174，/api -> 8082
```

```bash
cd customer-work-app
npm ci
npm run dev         # 5175，/api、/ws -> 8080
```

H5 首次使用可在 5175 页面直接注册，也可先用 API 建立测试账号；登录响应中的 `token` 用于 H5 WebSocket 和
`/api/customer/user/**`：

```bash
curl -fsS -X POST http://localhost:8080/api/customer/auth/register \
  -H 'Content-Type: application/json' \
  -d '{"username":"demo-user","password":"demo123456","nickname":"Demo"}'

curl -fsS -X POST http://localhost:8080/api/customer/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"username":"demo-user","password":"demo123456"}'

# 从登录响应复制 token
export CW_DEMO_TOKEN=eyJ...
curl -fsS -X POST http://localhost:8080/api/customer/user/sessions \
  -H "Authorization: Bearer ${CW_DEMO_TOKEN}"
```

admin 健康检查为 `http://localhost:8082/actuator/health`，开发 Swagger 为
`http://localhost:8082/swagger-ui.html`；生产 profile 同样默认关闭 Swagger。admin 的工单、坐席和部分运营功能会调用
8080，验收这些功能时必须同时保持 app-server 运行。

### 5.5 验证

```bash
# 本地全模块 Java 测试入口；无需模型 API Key
mvn -B -gs settings-central-direct.xml -s settings-central-direct.xml \
  clean test -Djacoco.skip=true

# 后台前端生产构建
cd customer-admin-web
npm ci
npm run build

# 回到仓库根，再构建 H5
cd ../customer-work-app
npm ci
npm run build

# Compose 结构与仓库密钥扫描
cd ..
docker compose config --quiet
bash scripts/verify-no-committed-secrets.sh
```

不在 README 固定测试数量，合并门禁以当前 CI 结果为准。依赖型集成测试会按环境条件执行或跳过；如果本机 6379 端口
已有不带项目密码的 Redis，先隔离该实例，避免把本地配置冲突误判为代码失败。更多坑位见
[新人必读](docs/新人必读.md)。

## 六、Roadmap

```mermaid
timeline
    title customer-work 能力演进
    section 已交付的核心实现
        AgentScope 2.0 GA : 单 Agent 客服主链 : 多 Agent 独立编排 : RAG、工具与 Skill
        产品闭环 : 用户与坐席双 WS : 7 态工单与 Outbox : 审批、CSAT、附件解析
        SaaS 与治理 : 租户和主体撤权 : 配额与账单 : EvalOps、ModelOps、FinOps : Trace 与安全 Replay
        控制与运营 : 版本发布和 ACK : 在线实验 : SLO 与业务结果 : AI 编码 P0~P2 和有限 P3
    section 下一阶段
        生产验证闭环 : 目标集群多 Pod 留证 : 网络出站留证
        企业身份与密钥 : 企业 SSO 与身份同步 : 外部 KMS
        效果与成本闭环 : 闭环效果趋势与复发聚类 : 质量成本联合门禁
        生态扩展 : Nacos AI A2A 发现 : 消息总线 : 远程沙箱和外部知识平台
```

Roadmap 按风险与验收出口排序，不承诺未经评估的日期，也不把“留有 SPI”写成“配置即可用”。

| 优先级 | 目标 | 主要交付物 | 验收出口 |
|---|---|---|---|
| R0 | 生产验证闭环 | 代码侧已交付：冻结目标实例集合、MCP headers SecretRef 与细粒度授权、推理 SDK DNS / 重定向出站约束、后台下发重试与采样参数、两实例真实 Nacos 演练。**剩余**：在目标 K8s 集群完成多 Pod 发布 / 回滚 / ACK 与网络出站留证 | 所有目标实例 ACK 后才显示整批 APPLIED；故障实例、旧 Worker、跨租户 dataId 与密钥不一致均有可重复演练和证据 |
| R1 | 数据主权与企业身份 | 退租归档、导出、擦除清单与回执已交付，覆盖 MySQL（含知识向量）、Redis、MinIO 与 Nacos 已发布配置，外部记忆与第三方平台列入回执的未覆盖范围。**剩余**：OIDC / SAML、SCIM、MFA；外部 KMS / Vault SecretRef | 单租户退租演练可证明数据完整交付且到期不可再访问（`TenantOffboardingDrillTest`）；身份停用 SLA 在方案评审时量化并纳入自动化演练 |
| R2 | 效果、知识与成本运营 | 闭环效果趋势与语义复发聚类；质量成本联合门禁；知识入库、增量索引、租户级敏感词与初始化种子 | 发布门禁同时约束经业务确认的质量、SLO 和预算阈值；趋势可下钻到闭环、版本、租户、主体、调用与证据快照 |
| R3 | Agent 与基础设施生态 | Nacos AI A2A 注册发现、RocketMQ 消息总线、RAGFlow / Haystack、远程 K8s / E2B 沙箱、Training 平台 | 每个适配器提供契约测试、故障降级检查单、租户隔离测试和最小生产部署样例；直接 A2A 导出与注册发现分开验收 |
| R4 | AI 编码完整形态 | 可持久化暂停 / 恢复、远程沙箱生命周期、向量化增量代码索引、多 Agent 协作编程与冲突治理 | 进程重启后任务可恢复；越权、超时、并发写冲突和部分失败都有显式状态机与回归测试，恢复时限在方案评审时量化 |

更细的治理缺口与上线前置条件见
[企业级 AI 智能体能力与运维边界](docs/企业级AI智能体能力与运维边界.md)；AI 编码范围见
[AI 编码助手需求文档](docs/AI编码助手需求文档.md)。

## 七、文档地图

| 想解决的问题 | 去读 |
|---|---|
| 15 分钟跑起来、看懂结构、知道改哪里 | [docs/新人必读.md](docs/新人必读.md) |
| 功能总表、配置项、接口速查、各功能用法与测试 | [docs/功能与配置全量参考.md](docs/功能与配置全量参考.md) |
| 企业级 Agent 治理、运维闭环、上线前置条件与剩余边界 | [docs/企业级AI智能体能力与运维边界.md](docs/企业级AI智能体能力与运维边界.md) |
| 架构原理、时序图、UML 类图、扩展点 | [docs/详细技术文档.md](docs/详细技术文档.md) |
| 多租户隔离模型、逐表归属、身份链路 | [docs/多租户架构设计.md](docs/多租户架构设计.md) |
| 后台数据范围、租户与用户级行过滤 | [docs/数据权限设计.md](docs/数据权限设计.md) |
| 全部接口的请求 / 响应示例（生产调用方视角） | [docs/生产接口使用手册.md](docs/生产接口使用手册.md) |
| 生产部署步骤、环境变量、建表、灰度回滚 | [docs/部署手册.md](docs/部署手册.md) |
| 1.x→2.0 API 映射、RC4→GA 变更、issue 核对 | [docs/MIGRATION-2.0.md](docs/MIGRATION-2.0.md) |
| 框架 open issues 与本项目链路的交叉评估 | [docs/生产就绪评估.md](docs/生产就绪评估.md) |
| 五套官方前端能力接入（8081 演示模块） | [docs/customer-channel操作文档.md](docs/customer-channel操作文档.md) |
| AI 编码助手需求与实施路线 | [docs/AI编码助手需求文档.md](docs/AI编码助手需求文档.md) |
| Agent 开发岗面试题库（项目实战、通用八股文、高级 / 资深进阶、基础补全四篇，含参考答案与追问） | [docs/interview/README.md](docs/interview/README.md) · [全库索引](docs/interview/INDEX.md) |
| 版本变化与兼容性 | [CHANGELOG.md](CHANGELOG.md) |
| 贡献流程与安全报告 | [CONTRIBUTING.md](CONTRIBUTING.md) · [SECURITY.md](SECURITY.md) |

## 八、重要边界

- **分支策略**：`main` 有分支保护、禁止直接 push，开发从 `main` 切分支走 PR；`legacy-main-1.0.12` 标签与
  `rc2.0` 分支为历史存档，不再更新。
- 基于官方坐标 `io.agentscope:agentscope-harness:2.0.5`（`agentscope-bom` 统一管理版本）；框架高速迭代，
  升级遇 API 不匹配请对照该版本源码微调。
- API Key 使用 `keyId + SHA-256 hash + scope + expiry + epoch`；生产门禁拒绝旧明文列表，原始 secret 只由调用方通过 Secret / KMS 保管。
- 客服业务库由 starter Flyway 管理；admin 在 dev / test 运行 Flyway、生产由 DBA 执行镜像 SQL。存量库升级只新增迁移，
  不修改已经部署的 Flyway 历史；迁移失败应阻断启动。
- 工单状态、事件轨迹和 Outbox 在同一本地事务中提交；消费语义为至少一次，处理器必须按稳定事件 ID 幂等。
- CI 会扫描当前提交中的常见密钥格式。若密钥曾进入 Git 历史，删除文件内容不足以止损，仍须立即吊销并轮换。
- app 的对话流采用 `Mono` / `Flux`，admin 是 Spring MVC 控制面；不要把 admin 的阻塞数据访问搬进响应式聊天线程。
- 默认 app 配置依赖 MySQL，真实对话依赖模型凭据；“外部服务不可达时部分测试跳过”不代表应用可以无依赖启动。
- 成本约束由主体 / 租户配额、预算与告警承担，当前没有自动切断模型调用的“成本熔断器”。
- 生产 profile 默认关闭 Swagger；健康检查以 `/actuator/health` 及 readiness / liveness 为准，不以端口监听或
  `/api/customer/health` 固定响应代替依赖就绪证明。
- 包名按模块划分，根均为 `com.richard.fyoung`：starter `…customerwork`、app-server `…customerworkapp`、
  channel `…customerchannel`、tools `…customertools`、admin-server `…customeradmin`、gateway `…customerworkgateway`。

## 九、关注作者

如果你对 AI 及本项目感兴趣，欢迎关注我的微信公众号 **AI赛博炼丹炉**，将带来更多高质量文章和干货。

<p align="center">
  <img src="docs/assets/wechat-qr.png" alt="微信公众号：AI赛博炼丹炉" width="420">
</p>
