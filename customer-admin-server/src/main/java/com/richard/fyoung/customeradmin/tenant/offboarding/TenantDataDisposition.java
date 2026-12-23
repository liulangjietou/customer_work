package com.richard.fyoung.customeradmin.tenant.offboarding;

/** 单项数据在退租时的处理方式。 */
public enum TenantDataDisposition {
    /** 归档后擦除。 */
    ERASE,
    /** 归档，但按账务或审计要求在平台保留。 */
    RETAIN,
    /** 缓存、计数或已在别处归档的副本，只擦除不归档。 */
    ERASE_ONLY
}
