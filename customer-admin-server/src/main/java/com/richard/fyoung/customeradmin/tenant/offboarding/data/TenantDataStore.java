package com.richard.fyoung.customeradmin.tenant.offboarding.data;

import java.util.List;

/**
 * 一处存放租户数据的存储。
 *
 * <p>归档必须可重复：数据不变时，两次归档每一项的摘要都相同，擦除前据此确认没有未交付的新数据。
 * 擦除必须幂等，中断后可从头重来。{@code checkpoint} 在每个可中断点调用，租约丢失时抛异常终止。</p>
 */
public interface TenantDataStore {

    String name();

    List<TenantDataItem> archive(String tenantId, TenantArchiveSink sink, Runnable checkpoint) throws Exception;

    List<TenantDataResidual> erase(String tenantId, Runnable checkpoint) throws Exception;

    /** 本存储因配置而没有处理的部分，写入清单与回执。 */
    default List<String> uncovered() {
        return List.of();
    }
}
