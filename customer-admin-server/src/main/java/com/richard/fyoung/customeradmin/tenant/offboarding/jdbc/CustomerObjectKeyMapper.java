package com.richard.fyoung.customeradmin.tenant.offboarding.jdbc;

import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/** 从客服端库取租户的对象键；放在 .jdbc 包以免被后台主库的 MapperScan 扫到，只能经客服端库门面使用。 */
public interface CustomerObjectKeyMapper {

    @InterceptorIgnore(tenantLine = "1")
    @Select("SELECT storage_path FROM cw_chat_attachment WHERE tenant_id = #{tenantId} "
        + "AND CAST(tenant_id AS BINARY) = CAST(#{tenantId} AS BINARY) AND storage_path IS NOT NULL AND storage_path <> ''")
    List<String> attachmentPaths(@Param("tenantId") String tenantId);

    @InterceptorIgnore(tenantLine = "1")
    @Select("SELECT avatar_url FROM cw_user WHERE tenant_id = #{tenantId} "
        + "AND CAST(tenant_id AS BINARY) = CAST(#{tenantId} AS BINARY) AND avatar_url IS NOT NULL AND avatar_url <> ''")
    List<String> avatarUrls(@Param("tenantId") String tenantId);
}
