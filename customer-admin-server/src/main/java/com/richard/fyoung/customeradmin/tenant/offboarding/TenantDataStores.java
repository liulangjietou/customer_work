package com.richard.fyoung.customeradmin.tenant.offboarding;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customeradmin.aiconfig.channel.RuntimePublishProperties;
import com.richard.fyoung.customeradmin.aiconfig.channel.publish.CustomerWorkConfigPublisher;
import com.richard.fyoung.customeradmin.config.VibeCodingWorkspaceProperties;
import com.richard.fyoung.customeradmin.sftp.file.VersionStorage;
import com.richard.fyoung.customeradmin.tenant.offboarding.data.JdbcTenantDataStore;
import com.richard.fyoung.customeradmin.tenant.offboarding.data.ObjectTenantDataStore;
import com.richard.fyoung.customeradmin.tenant.offboarding.data.PublishedConfigTenantDataStore;
import com.richard.fyoung.customeradmin.tenant.offboarding.data.RedisTenantDataStore;
import com.richard.fyoung.customeradmin.tenant.offboarding.data.TenantDataStore;
import com.richard.fyoung.customeradmin.tenant.offboarding.data.TenantObjectGroup;
import com.richard.fyoung.customeradmin.tenant.offboarding.data.TenantTablePolicy;
import com.richard.fyoung.customeradmin.tenant.offboarding.mapper.TenantObjectKeyMapper;
import com.richard.fyoung.customerwork.data.attachment.AttachmentProperties;
import com.richard.fyoung.customerwork.data.skill.storage.SkillContentPublisher;
import io.minio.MinioClient;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;
import redis.clients.jedis.JedisPool;
import redis.clients.jedis.JedisPoolConfig;

import javax.sql.DataSource;
import java.util.ArrayList;
import java.util.List;

/**
 * 退租覆盖的全部存储，按擦除顺序排列。
 *
 * <p>外部存储在前、业务库在后：对象键、技能编码和 dataId 都要从业务表里取，
 * 表行先删的话，中断重试时就再也找不到外部那部分数据。</p>
 */
@Component
public class TenantDataStores implements DisposableBean {

    public static final String ADMIN_STORE = "admin-db";
    public static final String CUSTOMER_WORK_STORE = "customer-work-db";

    /** 平台无法替客户确认的范围，写进清单与回执，避免回执被理解成「所有副本都已删除」。 */
    private static final List<String> OUT_OF_SCOPE = List.of(
        "外部长期记忆服务（mem0、百炼等）中由平台账号写入的内容",
        "外部知识库、第三方渠道与模型厂商侧保留的数据",
        "应用日志、链路与监控指标，按各自保留期过期",
        "数据库备份、binlog 与对象存储历史版本，按各自保留期过期",
        "代码托管平台上已推送的仓库",
        "各节点的本地临时目录、Nacos 客户端快照与进程内缓存，重启或过期后消失");

    private final List<TenantDataStore> stores;
    private final JedisPool customerRedisPool;

    public TenantDataStores(DataSource adminDataSource, CustomerOffboardingGatewayProvider customerGateway,
                            TenantObjectKeyMapper objectKeyMapper, JedisPool adminRedisPool,
                            CustomerWorkConfigPublisher configPublisher,
                            List<SkillContentPublisher> skillPublishers,
                            AttachmentProperties attachmentProperties,
                            VibeCodingWorkspaceProperties workspaceProperties,
                            RuntimePublishProperties runtimePublishProperties,
                            TenantOffboardingProperties properties, ObjectMapper objectMapper) {
        TenantOffboardingProperties.CustomerRedis redis = properties.getCustomerRedis();
        this.customerRedisPool = redis.isEnabled() ? customerRedisPool(redis) : null;
        this.stores = List.of(
            new PublishedConfigTenantDataStore(
                runtimePublishProperties.getNacos().isEnabled()
                    ? tenantId -> configPublisher.removeTenantConfigs(
                        tenantId, objectKeyMapper.publishedDataIds(tenantId))
                    : null,
                objectKeyMapper::skillCodes, skillPublishers),
            redisStore(adminRedisPool, redis, objectMapper),
            objectStore(customerGateway, objectKeyMapper, attachmentProperties, workspaceProperties,
                properties, objectMapper),
            new JdbcTenantDataStore(CUSTOMER_WORK_STORE, () -> customerGateway.get().dataSource(),
                TenantTablePolicy.customerWork(), objectMapper),
            new JdbcTenantDataStore(ADMIN_STORE, () -> adminDataSource,
                TenantTablePolicy.admin(), objectMapper));
    }

    public List<TenantDataStore> inEraseOrder() {
        return stores;
    }

    public List<String> uncovered() {
        List<String> result = new ArrayList<>();
        stores.forEach(store -> result.addAll(store.uncovered()));
        result.addAll(OUT_OF_SCOPE);
        return result;
    }

    @Override
    public void destroy() {
        if (customerRedisPool != null) {
            customerRedisPool.close();
        }
    }

    private RedisTenantDataStore redisStore(JedisPool adminRedisPool,
                                            TenantOffboardingProperties.CustomerRedis redis,
                                            ObjectMapper objectMapper) {
        List<RedisTenantDataStore.KeyGroup> groups = new ArrayList<>();
        groups.add(new RedisTenantDataStore.KeyGroup("admin-chat-cache", adminRedisPool, false,
            tenantId -> "admin:chat:messages:" + tenantId + "::"));
        if (customerRedisPool == null) {
            return new RedisTenantDataStore(groups,
                List.of("已关闭客服端 Redis 处理，会话状态与配额计数未归档也未擦除"), objectMapper);
        }
        // 框架拼接会话键时 keyPrefix 与租户之间没有分隔符，租户之后以斜杠结尾
        groups.add(new RedisTenantDataStore.KeyGroup("session-state", customerRedisPool, true,
            tenantId -> redis.getSessionKeyPrefix() + tenantId + "/"));
        groups.add(new RedisTenantDataStore.KeyGroup("quota-counter", customerRedisPool, false,
            tenantId -> redis.getCounterKeyPrefix() + "quota:" + tenantId + ":"));
        return new RedisTenantDataStore(groups, List.of(), objectMapper);
    }

    private ObjectTenantDataStore objectStore(CustomerOffboardingGatewayProvider customerGateway,
                                              TenantObjectKeyMapper objectKeyMapper,
                                              AttachmentProperties attachmentProperties,
                                              VibeCodingWorkspaceProperties workspace,
                                              TenantOffboardingProperties properties,
                                              ObjectMapper objectMapper) {
        AttachmentProperties.Minio minio = attachmentProperties.getStorage().getMinio();
        MinioClient attachments = client(minio.getEndpoint(), minio.getAccessKey(), minio.getSecretKey());
        MinioClient workspaces = client(workspace.getEndpoint(), workspace.getAccessKey(), workspace.getSecretKey());
        String customerBucket = properties.getCustomerAttachmentBucket();
        return new ObjectTenantDataStore(List.of(
            new TenantObjectGroup("sftp-versions", attachments, minio.getBucket(),
                tenantId -> ObjectTenantDataStore.listByPrefix(attachments, minio.getBucket(),
                    VersionStorage.prefix(tenantId))),
            new TenantObjectGroup("admin-attachments", attachments, minio.getBucket(),
                objectKeyMapper::attachmentPaths),
            new TenantObjectGroup("customer-attachments", attachments, customerBucket,
                tenantId -> customerGateway.get().objectKeys().attachmentPaths(tenantId)),
            new TenantObjectGroup("customer-avatars", attachments, customerBucket,
                tenantId -> customerGateway.get().objectKeys().avatarUrls(tenantId).stream()
                    .map(TenantDataStores::avatarKey).toList()),
            new TenantObjectGroup("vibecoding-workspaces", workspaces, workspace.getBucket(),
                tenantId -> ObjectTenantDataStore.listByPrefix(workspaces, workspace.getBucket(),
                    workspace.getPrefix() + tenantId + "::"))), objectMapper);
    }

    /** 头像地址形如 {@code /api/avatars/{yyyyMM}/{file}}，对象键是最后两段；前缀可配置，故从末尾取。 */
    static String avatarKey(String avatarUrl) {
        String[] segments = avatarUrl.split("/");
        return segments.length < 2 ? avatarUrl
            : segments[segments.length - 2] + "/" + segments[segments.length - 1];
    }

    private static MinioClient client(String endpoint, String accessKey, String secretKey) {
        return MinioClient.builder().endpoint(endpoint).credentials(accessKey, secretKey).build();
    }

    private static JedisPool customerRedisPool(TenantOffboardingProperties.CustomerRedis redis) {
        JedisPoolConfig config = new JedisPoolConfig();
        config.setJmxEnabled(false);
        config.setTestOnBorrow(true);
        String password = redis.getPassword();
        return password == null || password.isBlank()
            ? new JedisPool(config, redis.getHost(), redis.getPort())
            : new JedisPool(config, redis.getHost(), redis.getPort(), 2000, password);
    }
}
