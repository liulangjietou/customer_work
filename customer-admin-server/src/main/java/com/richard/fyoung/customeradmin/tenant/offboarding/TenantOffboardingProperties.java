package com.richard.fyoung.customeradmin.tenant.offboarding;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 退租归档与擦除配置（{@code admin.tenant-offboarding.*}）。 */
@Data
@Component
@ConfigurationProperties(prefix = "admin.tenant-offboarding")
public class TenantOffboardingProperties {

    /** 是否在本实例运行归档/擦除 Worker；关闭后任务停留在排队状态。 */
    private boolean workerEnabled = true;
    private long scanIntervalMs = 5000;
    /** 租约时长；执行期间每三分之一租约续期一次。 */
    private long leaseMs = 120000;
    /** 单个阶段自动重试次数，用尽后等待人工重试。 */
    private int maxAttempts = 5;
    private long baseBackoffMs = 30000;
    private long maxBackoffMs = 600000;
    /** 归档包保留天数，到期后不可下载并被删除。 */
    private int archiveRetentionDays = 30;
    /** 发起归档后至少间隔多久才能申请擦除，留给在途请求与异步写入收尾。 */
    private long eraseQuietPeriodMinutes = 60;
    /** 归档包独立桶；与附件共用同一对象存储端点和凭据。 */
    private String archiveBucket = "customer-admin-offboarding";
    /** 客服端附件与头像所在的桶，须与客服端 CUSTOMER_WORK_ATTACHMENT_BUCKET 一致。 */
    private String customerAttachmentBucket = "customer-work-attachments";
    private CustomerRedis customerRedis = new CustomerRedis();

    /** 客服端 Redis：存放会话状态与租户配额计数，可能与后台不是同一个实例。 */
    @Data
    public static class CustomerRedis {
        /** 关闭后不处理客服端 Redis，回执会如实标为未覆盖。 */
        private boolean enabled = true;
        private String host = "localhost";
        private int port = 6379;
        private String password;
        /** 须与客服端 customer-work.session.redis.key-prefix 一致。 */
        private String sessionKeyPrefix = "customer-work";
        /** 须与客服端 customer-work.distributed.counter-key-prefix 一致。 */
        private String counterKeyPrefix = "cw:counter:";
    }
}
