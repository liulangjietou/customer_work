package com.richard.fyoung.customeradmin.tenant.offboarding.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.richard.fyoung.customeradmin.tenant.offboarding.entity.TenantOffboardingItem;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 退租数据清单 Mapper。 */
public interface TenantOffboardingItemMapper extends BaseMapper<TenantOffboardingItem> {

    List<TenantOffboardingItem> listByTask(@Param("taskId") String taskId);

    int deleteByTask(@Param("taskId") String taskId);

    /** 写入擦除复查结果；归档时不存在的项（如只擦除的缓存）在此补录。 */
    int upsertResidual(TenantOffboardingItem item);
}
