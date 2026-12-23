package com.richard.fyoung.customerwork.safety.tenant;

/**
 * 租户专属 Nacos dataId 的唯一命名规则。
 *
 * <p>发布端与订阅端必须算出同一个 dataId。两端各拼一遍时，任何一侧改了规则都不会报错，
 * 只表现为发布成功但实例永远收不到。</p>
 *
 * @author owlzhangfq@gmail.com
 */
public final class TenantScopedDataIds {

    private static final String TENANT_INFIX = "-tenant-";

    private TenantScopedDataIds() {
    }

    /** 返回 {@code <基础 dataId>-tenant-<规范租户码>}；租户码非法时拒绝，避免写进无人订阅的键。 */
    public static String of(String baseDataId, String tenantId) {
        if (!TenantContext.isValidTenantId(tenantId)) {
            throw new IllegalArgumentException("tenant scoped data id requires a valid tenant");
        }
        return baseDataId + TENANT_INFIX + TenantContext.canonicalizeTenantId(tenantId);
    }
}
