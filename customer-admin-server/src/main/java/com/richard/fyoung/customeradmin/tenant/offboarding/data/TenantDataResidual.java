package com.richard.fyoung.customeradmin.tenant.offboarding.data;

import com.richard.fyoung.customeradmin.tenant.offboarding.TenantDataDisposition;

/**
 * 一项数据擦除后的复查结果。
 *
 * @param residual 复查仍存在的数量；空表示目标只返回了删除成功、无法复查
 */
public record TenantDataResidual(String store, String name, TenantDataDisposition disposition,
                                 Long residual, String note) {
}
