package com.richard.fyoung.customeradmin.tenant.offboarding.mapper;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 从后台库取租户在外部存储中的对象键与发布目标。包含已逻辑删除的行，它们的对象可能还在。 */
public interface TenantObjectKeyMapper {

    @InterceptorIgnore(tenantLine = "1")
    @Select("SELECT storage_path FROM ai_chat_attachment WHERE tenant_id = #{tenantId} "
        + "AND CAST(tenant_id AS BINARY) = CAST(#{tenantId} AS BINARY) AND storage_path IS NOT NULL AND storage_path <> ''")
    List<String> attachmentPaths(@Param("tenantId") String tenantId);

    @InterceptorIgnore(tenantLine = "1")
    @Select("SELECT skill_code FROM ai_skill WHERE tenant_id = #{tenantId} "
        + "AND CAST(tenant_id AS BINARY) = CAST(#{tenantId} AS BINARY)")
    List<String> skillCodes(@Param("tenantId") String tenantId);

    /** 历史发布过的 dataId；配置项改名后旧配置仍留在 Nacos。 */
    @InterceptorIgnore(tenantLine = "1")
    @Select("SELECT DISTINCT data_id FROM ai_runtime_publish_task WHERE tenant_id = #{tenantId} "
        + "AND CAST(tenant_id AS BINARY) = CAST(#{tenantId} AS BINARY) AND data_id IS NOT NULL")
    List<String> publishedDataIds(@Param("tenantId") String tenantId);
}
