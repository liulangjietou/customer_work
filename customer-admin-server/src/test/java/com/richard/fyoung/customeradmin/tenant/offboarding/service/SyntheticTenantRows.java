package com.richard.fyoung.customeradmin.tenant.offboarding.service;

import com.richard.fyoung.customeradmin.tenant.offboarding.data.TenantTablePolicy;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * 给一个库里每张带租户归属的表各造一行数据。
 *
 * <p>表与列都取自 information_schema，新增业务表自动进入演练范围；
 * 取值刻意不落在任何状态枚举里，后台巡检因此不会认领这些行。</p>
 */
final class SyntheticTenantRows {

    static final String SECRET = "PLAINSECRET";
    private static final String TENANT_COLUMN = "tenant_id";

    private final JdbcTemplate jdbc;
    private final TenantTablePolicy policy;
    private final Map<String, List<Map<String, Object>>> columns = new TreeMap<>();
    private int sequence = 100;

    SyntheticTenantRows(JdbcTemplate jdbc, TenantTablePolicy policy) {
        this.jdbc = jdbc;
        this.policy = policy;
        for (Map<String, Object> column : jdbc.queryForList("""
            SELECT c.TABLE_NAME AS t, c.COLUMN_NAME AS c, c.DATA_TYPE AS type, c.EXTRA AS extra,
                   c.CHARACTER_MAXIMUM_LENGTH AS len, c.GENERATION_EXPRESSION AS gen
            FROM information_schema.COLUMNS c JOIN information_schema.TABLES t
              ON t.TABLE_SCHEMA = c.TABLE_SCHEMA AND t.TABLE_NAME = c.TABLE_NAME AND t.TABLE_TYPE = 'BASE TABLE'
            WHERE c.TABLE_SCHEMA = DATABASE() ORDER BY c.TABLE_NAME, c.ORDINAL_POSITION""")) {
            columns.computeIfAbsent((String) column.get("t"), key -> new ArrayList<>()).add(column);
        }
    }

    /** 合成值不满足业务取值约束；只在临时库里停用。 */
    void relaxChecks() {
        jdbc.queryForList("""
            SELECT TABLE_NAME AS t, CONSTRAINT_NAME AS c FROM information_schema.TABLE_CONSTRAINTS
            WHERE CONSTRAINT_SCHEMA = DATABASE() AND CONSTRAINT_TYPE = 'CHECK'""")
            .forEach(row -> jdbc.execute(
                "ALTER TABLE `" + row.get("t") + "` ALTER CHECK `" + row.get("c") + "` NOT ENFORCED"));
    }

    /** 演练覆盖的表：带租户列或已登记归属列，不含租户主表与退租自身的表。 */
    List<String> tables() {
        return columns.keySet().stream()
            .filter(table -> !policy.platformEvidence().contains(table) && !"sys_tenant".equals(table))
            .filter(table -> ownerColumn(table) != null).toList();
    }

    void insertInto(String tenantId) {
        tables().forEach(table -> insert(table, tenantId));
    }

    void insert(String table, String tenantId) {
        Map<String, Object> values = new LinkedHashMap<>();
        String owner = ownerColumn(table);
        int number = ++sequence;
        for (Map<String, Object> column : columns.get(table)) {
            String name = (String) column.get("c");
            if (((String) column.get("extra")).contains("auto_increment")
                || !((String) column.get("gen")).isEmpty() || "deleted".equals(name)) {
                continue;
            }
            values.put("`" + name + "`", name.equals(owner)
                ? ownerValue(table, tenantId, number) : value(table, name, column, number));
        }
        jdbc.update("INSERT INTO `" + table + "` (" + String.join(",", values.keySet()) + ") VALUES ("
            + String.join(",", values.keySet().stream().map(key -> "?").toList()) + ")", values.values().toArray());
    }

    /** 某租户在一张表里的全部内容，用于前后比对。 */
    List<String> rows(String table, String tenantId) {
        String separator = separator(table);
        String owner = ownerColumn(table);
        String where = separator == null ? "BINARY `" + owner + "` = ?"
            : "LEFT(BINARY `" + owner + "`, " + (tenantId + separator).length() + ") = ?";
        return jdbc.queryForList("SELECT * FROM `" + table + "` WHERE " + where + " ORDER BY 1",
            separator == null ? tenantId : tenantId + separator).stream().map(row -> {
                row.replaceAll((key, value) -> value instanceof byte[] bytes ? HexFormat.of().formatHex(bytes) : value);
                return row.toString();
            }).toList();
    }

    Map<String, List<String>> allRows(String tenantId) {
        Map<String, List<String>> result = new TreeMap<>();
        tables().forEach(table -> result.put(table, rows(table, tenantId)));
        return result;
    }

    private String ownerColumn(String table) {
        return policy.keyed().stream().filter(keyed -> keyed.table().equals(table))
            .map(TenantTablePolicy.KeyedTable::column).findFirst()
            .orElseGet(() -> columns.get(table).stream().anyMatch(c -> TENANT_COLUMN.equals(c.get("c")))
                ? TENANT_COLUMN : null);
    }

    private String separator(String table) {
        return policy.keyed().stream().filter(keyed -> keyed.table().equals(table))
            .map(TenantTablePolicy.KeyedTable::separator).findFirst().orElse(null);
    }

    private String ownerValue(String table, String tenantId, int number) {
        String separator = separator(table);
        return separator == null ? tenantId : tenantId + separator + "s" + number;
    }

    private Object value(String table, String name, Map<String, Object> column, int number) {
        String type = ((String) column.get("type")).toLowerCase();
        if (policy.secretJson().getOrDefault(table, Set.of()).contains(name)) {
            return "{\"headers\":{\"X-Any\":\"" + SECRET + number + "\"},\"apiKey\":\"" + SECRET + number + "\"}";
        }
        return switch (type) {
            case "tinyint", "bit" -> 0;
            case "smallint", "mediumint", "int", "bigint" -> number;
            case "decimal", "double", "float" -> 1;
            case "date" -> "2026-01-02";
            case "datetime", "timestamp" -> "2026-01-02 03:04:05";
            case "blob", "mediumblob", "longblob", "binary", "varbinary" -> new byte[] {(byte) number, 0, 10, 13, -1};
            case "json" -> "{\"n\":" + number + "}";
            case "char", "varchar", "tinytext", "text", "mediumtext", "longtext" -> {
                String text = policy.secretColumns().getOrDefault(table, Set.of()).contains(name)
                    ? SECRET + number : name.endsWith("_json") ? "{\"n\":" + number + "}" : "x" + number;
                long length = ((Number) column.get("len")).longValue();
                yield text.length() > length ? text.substring(0, (int) length) : text;
            }
            default -> throw new IllegalStateException("unsupported type " + type + " in " + table + "." + name);
        };
    }
}
