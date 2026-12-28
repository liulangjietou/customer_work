package com.richard.fyoung.customeradmin.tenant.offboarding.data;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * 以结构快照核对退租清单：新增的表和凭据列必须先归类，否则退租会漏擦数据或把凭据写进归档。
 */
class TenantTablePolicyContractTest {

    private static final Path SNAPSHOTS = Path.of("..", "mysql", "schema-snapshot");
    private static final Pattern TABLE = Pattern.compile(
        "CREATE TABLE (?:IF NOT EXISTS )?`(\\w+)` \\((.*?)\\n\\)", Pattern.DOTALL);
    private static final Pattern COLUMN = Pattern.compile("^\\s+`(\\w+)` ", Pattern.MULTILINE);
    private static final Pattern CREDENTIAL_NAME = Pattern.compile(
        ".*(pass|secret|token|cipher|credential|api_?key|private_key|access_key|salt|headers|cookie|auth).*");
    /** 名称像凭据但只是计数、版本、引用编号、状态或页面选择器的列。 */
    private static final Pattern NOT_CREDENTIAL = Pattern.compile(
        "\\w*_tokens|max_output_tokens_override|token_limit|token_prefix"
            + "|secret_ref_id|\\w*secret_version|passed|passed_checks|pass_rate"
            + "|password_selector|auth_status|auth_epoch|subject_authenticated");
    /** 框架自建，不在迁移与快照里。 */
    private static final Set<String> FRAMEWORK_TABLES = Set.of("agentscope_sessions", "flyway_schema_history");

    @Test
    void admin_shouldClassifyEveryTableAndCredentialColumn() throws IOException {
        assertClassified(columnsByTable("customer_admin.sql"), TenantTablePolicy.admin());
    }

    @Test
    void customerWork_shouldClassifyEveryTableAndCredentialColumn() throws IOException {
        assertClassified(columnsByTable("agent_scope_customer_work.sql"), TenantTablePolicy.customerWork());
    }

    private static void assertClassified(Map<String, Set<String>> schema, TenantTablePolicy policy) {
        Set<String> keyed = new TreeSet<>(policy.keyed().stream().map(TenantTablePolicy.KeyedTable::table).toList());
        Set<String> unclassified = new TreeSet<>();
        Set<String> exposed = new TreeSet<>();
        schema.forEach((table, columns) -> {
            if (!columns.contains("tenant_id") && !keyed.contains(table) && !policy.global().contains(table)
                && !policy.platformEvidence().contains(table)) {
                unclassified.add(table);
            }
            columns.stream()
                .filter(column -> CREDENTIAL_NAME.matcher(column).matches())
                .filter(column -> !NOT_CREDENTIAL.matcher(column).matches())
                .filter(column -> !policy.secretColumn(table, column))
                .forEach(column -> exposed.add(table + "." + column));
        });
        assertEquals(Set.of(), unclassified, "没有 tenant_id 的表须登记归属列或确认为全局表");
        assertEquals(Set.of(), exposed, "疑似凭据列须登记为遮盖列，确认不是凭据的加进 NOT_CREDENTIAL");
        assertRegistrationsExist(schema, policy);
    }

    /** 登记指向不存在的表或列时，规则会静默失效。 */
    private static void assertRegistrationsExist(Map<String, Set<String>> schema, TenantTablePolicy policy) {
        Set<String> registered = new LinkedHashSet<>();
        Stream.of(policy.retained().keySet(), policy.platformEvidence(), policy.global()).forEach(tables ->
            tables.forEach(table -> registered.add(table + ".")));
        policy.keyed().forEach(keyed -> registered.add(keyed.table() + "." + keyed.column()));
        List.of(policy.secretColumns(), policy.secretJson()).forEach(group ->
            group.forEach((table, columns) -> columns.forEach(column -> registered.add(table + "." + column))));
        for (String entry : registered) {
            String[] parts = entry.split("\\.", 2);
            if (FRAMEWORK_TABLES.contains(parts[0])) {
                continue;
            }
            assertTrue(schema.containsKey(parts[0]), "登记的表不存在：" + parts[0]);
            assertTrue(parts[1].isEmpty() || schema.get(parts[0]).contains(parts[1]), "登记的列不存在：" + entry);
        }
    }

    private static Map<String, Set<String>> columnsByTable(String snapshot) throws IOException {
        Map<String, Set<String>> schema = new TreeMap<>();
        Matcher table = TABLE.matcher(Files.readString(SNAPSHOTS.resolve(snapshot)));
        while (table.find()) {
            Set<String> columns = new LinkedHashSet<>();
            Matcher column = COLUMN.matcher(table.group(2));
            while (column.find()) {
                columns.add(column.group(1));
            }
            schema.put(table.group(1), columns);
        }
        assertTrue(schema.size() > 40, "没有从快照解析出足够的表：" + schema.size());
        return schema;
    }
}
