package com.richard.fyoung.customeradmin.tenant.offboarding.data;

import com.richard.fyoung.customeradmin.tenant.offboarding.TenantDataDisposition;

/**
 * 归档扫描得到的一项数据。
 *
 * @param sha256 归档内容摘要，没有数据时为空；客户可对包内文件自行复算
 */
public record TenantDataItem(String store, String name, TenantDataDisposition disposition,
                             long count, long bytes, String sha256, String note) {

    public static TenantDataItem empty(String store, String name, TenantDataDisposition disposition, String note) {
        return new TenantDataItem(store, name, disposition, 0L, 0L, null, note);
    }
}
