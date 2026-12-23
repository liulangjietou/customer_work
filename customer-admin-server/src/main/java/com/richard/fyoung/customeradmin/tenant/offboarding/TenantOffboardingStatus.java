package com.richard.fyoung.customeradmin.tenant.offboarding;

/** 退租任务状态；ARCHIVING / ERASING 由 Worker 认领，其余等待人工或已终结。 */
public enum TenantOffboardingStatus {
    ARCHIVING,
    ARCHIVE_FAILED,
    /** 归档可下载，等待确认交付与批准擦除。 */
    ARCHIVED,
    /** 擦除前核对发现归档之后数据又变了，尚未删除任何数据，需要重新归档。 */
    ARCHIVE_STALE,
    /** 归档到期已删除而数据未擦除，需要重新归档。 */
    ARCHIVE_EXPIRED,
    /** 已被更新的归档取代。 */
    SUPERSEDED,
    ERASING,
    ERASE_FAILED,
    ERASED;

    /** 只有尚未进入擦除的任务能被新归档取代；进入擦除后数据可能已不完整，再归档只会得到残缺的包。 */
    public boolean replaceable() {
        return this == ARCHIVE_FAILED || this == ARCHIVED || this == ARCHIVE_STALE || this == ARCHIVE_EXPIRED;
    }
}
