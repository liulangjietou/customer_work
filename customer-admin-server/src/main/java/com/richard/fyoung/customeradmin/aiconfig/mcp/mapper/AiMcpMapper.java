package com.richard.fyoung.customeradmin.aiconfig.mcp.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.richard.fyoung.customeradmin.aiconfig.mcp.entity.AiMcp;
import org.apache.ibatis.annotations.Select;

import java.util.List;

/**
 * MCP Mapper。
 * @author owlzhangfq@gmail.com
 */
public interface AiMcpMapper extends BaseMapper<AiMcp> {

    /** 生产启动门禁专用：扫描所有租户的启用项，调用方只能检查凭据存储形态。 */
    @InterceptorIgnore(tenantLine = "1")
    @Select("SELECT * FROM ai_mcp WHERE deleted = 0 AND status = 1")
    List<AiMcp> selectAllEnabledForProductionValidation();

    /** 契约定时检测专用（不含已退租租户）：只取定位所需的两列，具体读取须先恢复所属租户。 */
    @InterceptorIgnore(tenantLine = "1")
    @Select("SELECT id, tenant_id FROM ai_mcp WHERE deleted = 0 AND status = 1 "
        + "AND NOT EXISTS (SELECT 1 FROM sys_tenant t WHERE t.tenant_code = ai_mcp.tenant_id "
        + "AND t.status = 'TERMINATED') ORDER BY id")
    List<AiMcp> selectAllEnabledIds();
}
