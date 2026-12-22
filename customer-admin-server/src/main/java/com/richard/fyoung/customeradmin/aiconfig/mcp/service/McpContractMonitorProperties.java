package com.richard.fyoung.customeradmin.aiconfig.mcp.service;

import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** MCP 契约定时检测配置。默认关闭：检测会真实连接每个已启用的 MCP，stdio 类型还会启动子进程。 */
@Data
@Component
@ConfigurationProperties(prefix = "admin.mcp-contract-monitor")
public class McpContractMonitorProperties {

    private boolean enabled = false;
    /** 两轮检测之间的间隔（分钟）。 */
    private long intervalMinutes = 360L;
}
