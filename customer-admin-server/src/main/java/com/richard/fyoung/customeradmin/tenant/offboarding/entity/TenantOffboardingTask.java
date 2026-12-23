package com.richard.fyoung.customeradmin.tenant.offboarding.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import com.richard.fyoung.customeradmin.tenant.offboarding.TenantOffboardingStatus;
import lombok.Data;

/** 退租归档与擦除任务；同时是平台保留的退租证据。 */
@Data
@TableName("sys_tenant_offboarding_task")
public class TenantOffboardingTask {

    @TableId(type = IdType.INPUT)
    private String id;
    private Long seq;
    private String tenantId;
    private String activeKey;
    private String status;
    private Long requestedBy;
    private String requestedByName;
    private String archiveObject;
    private Long archiveBytes;
    private String archiveSha256;
    private Long archivedAtMs;
    private Long archiveExpiresAtMs;
    private Long archivePurgedAtMs;
    private Integer downloadCount;
    private Long lastDownloadedAtMs;
    private Long deliveredAtMs;
    private String deliveredByName;
    private String governedRequestId;
    private String governedTenantId;
    private Long eraseStartedAtMs;
    private Long erasedAtMs;
    private String receiptJson;
    private String receiptSha256;
    private Integer attempts;
    private Long nextAttemptAtMs;
    private String leaseOwner;
    private Long leaseUntilMs;
    private String lastError;
    private Long createdAtMs;
    private Long updatedAtMs;

    public TenantOffboardingStatus currentStatus() {
        return TenantOffboardingStatus.valueOf(status);
    }

    /** 到期即不可访问，不等清理任务真正删掉对象。 */
    public boolean archiveAvailable(long nowMs) {
        return archiveObject != null && archivePurgedAtMs == null
            && archiveExpiresAtMs != null && archiveExpiresAtMs > nowMs;
    }

    public boolean delivered() {
        return deliveredAtMs != null;
    }

    public boolean eraseStarted() {
        return eraseStartedAtMs != null;
    }
}
