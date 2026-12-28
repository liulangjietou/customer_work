package com.richard.fyoung.customeradmin.tenant.offboarding.data;

import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 一个业务库里各表的退租处理规则。
 *
 * <p>带 {@code tenant_id} 的表默认归档后擦除，新表不登记也会被处理；这里只登记例外。
 * 没有 {@code tenant_id} 又未登记的表会写进清单的未分类列表，并由契约测试拦下。</p>
 *
 * @param retained         归档但保留的表及理由
 * @param platformEvidence 平台侧退租证据，既不归档也不擦除
 * @param keyed            没有 tenant_id、靠其它列识别归属的表
 * @param global           没有 tenant_id 且确认不含租户数据的表
 * @param secretColumns    整列遮盖的凭据列
 * @param secretJson       正文为 JSON、内部含凭据的列
 */
public record TenantTablePolicy(Map<String, String> retained, Set<String> platformEvidence,
                                List<KeyedTable> keyed, Set<String> global,
                                Map<String, Set<String>> secretColumns, Map<String, Set<String>> secretJson) {

    /** @param separator 归属列以「租户编码 + 分隔符」开头；空表示该列就等于租户编码 */
    public record KeyedTable(String table, String column, String separator) {
    }

    public static TenantTablePolicy admin() {
        return new TenantTablePolicy(
            Map.of(
                "cw_tenant_usage_daily", "账务结算依据，平台按财务要求保留",
                "ai_governed_change_request", "高风险变更的双人复核记录，平台保留",
                "ai_governance_audit_event", "治理审计哈希链，删除会使链条断裂",
                "sys_tenant_access_publish_task", "访问撤权的投递证据，平台保留",
                "sys_tenant", "租户编码不可复用，保留主记录并清空联系信息"),
            Set.of("sys_tenant_offboarding_task", "sys_tenant_offboarding_item"),
            List.of(
                new KeyedTable("ai_chat_session_state", "session_id", "::"),
                new KeyedTable("sys_tenant", "tenant_code", null)),
            Set.of("ai_model_price", "ai_system_tool", "cw_usage_aggregation_lock", "login_carousel_image",
                "sys_menu_change_log", "sys_permission", "flyway_schema_history", "tool_sftp_allowlist"),
            Map.ofEntries(
                Map.entry("ai_channel_robot", Set.of("app_secret_cipher", "encoding_aes_key_cipher")),
                Map.entry("ai_knowledge_base", Set.of("api_key", "extra_headers")),
                Map.entry("ai_knowledge_base_version", Set.of("api_key", "extra_headers")),
                Map.entry("ai_model_config", Set.of("api_key")),
                Map.entry("ai_model_experiment", Set.of("assignment_salt")),
                Map.entry("ai_secret_material", Set.of("cipher_text")),
                Map.entry("tool_sftp_connection", Set.of("password_cipher", "private_key_cipher", "passphrase_cipher")),
                Map.entry("sql_datasource", Set.of("password")),
                Map.entry("sys_user", Set.of("password")),
                Map.entry("workbench_site", Set.of("password")),
                Map.entry("workbench_token", Set.of("token_hash"))),
            Map.of(
                "ai_config_version", Set.of("content"),
                "ai_mcp", Set.of("config")));
    }

    public static TenantTablePolicy customerWork() {
        return new TenantTablePolicy(
            Map.of(), Set.of(),
            // 框架自建表，使用 MySQL 会话存储时才存在
            List.of(new KeyedTable("agentscope_sessions", "session_id", ":")),
            Set.of("flyway_schema_history"),
            Map.of("cw_user", Set.of("password_hash")),
            Map.of());
    }

    boolean secretColumn(String table, String column) {
        return secretColumns.getOrDefault(table, Set.of()).contains(column);
    }

    boolean secretJsonColumn(String table, String column) {
        return secretJson.getOrDefault(table, Set.of()).contains(column);
    }
}
