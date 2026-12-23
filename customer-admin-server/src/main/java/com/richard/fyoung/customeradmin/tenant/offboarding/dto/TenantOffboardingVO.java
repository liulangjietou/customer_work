package com.richard.fyoung.customeradmin.tenant.offboarding.dto;

import lombok.Data;

import java.util.List;

/** 退租归档与擦除进度。 */
@Data
public class TenantOffboardingVO {

    private String taskId;
    private String tenantId;
    private String status;
    private String requestedByName;
    private Long createdAtMs;
    private Long archiveBytes;
    private String archiveSha256;
    private Long archivedAtMs;
    private Long archiveExpiresAtMs;
    /** 归档包当前能否下载；到期后立即为 false。 */
    private boolean archiveAvailable;
    private Integer downloadCount;
    private Long lastDownloadedAtMs;
    private Long deliveredAtMs;
    private String deliveredByName;
    private String governedRequestId;
    private Long eraseStartedAtMs;
    private Long erasedAtMs;
    private String receiptJson;
    private String receiptSha256;
    private Integer attempts;
    private String lastError;
    /** 当前还不能申请擦除的原因；空列表表示可以申请。仅在归档已完成时计算。 */
    private List<String> eraseBlockers = List.of();
    private List<Item> items = List.of();

    @Data
    public static class Item {
        private String storeName;
        private String itemName;
        private String disposition;
        private Long archivedCount;
        private Long archivedBytes;
        private String archivedSha256;
        private Long residualCount;
        private String note;
    }
}
