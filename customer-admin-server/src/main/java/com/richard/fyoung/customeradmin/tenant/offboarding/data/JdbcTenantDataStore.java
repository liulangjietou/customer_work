package com.richard.fyoung.customeradmin.tenant.offboarding.data;

import com.fasterxml.jackson.core.JsonGenerator;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customeradmin.tenant.offboarding.TenantDataDisposition;

import javax.sql.DataSource;
import java.io.IOException;
import java.io.OutputStream;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * 业务库的归档与擦除。
 *
 * <p>表清单来自 information_schema，新增的业务表自动纳入，不依赖人工登记。表名因此是运行时才知道的，
 * 无法写进 Mapper XML，这里是项目「代码中不写 SQL」约定的例外：动态部分只有标识符，
 * 全部经白名单正则校验，取值一律走参数绑定。</p>
 */
public class JdbcTenantDataStore implements TenantDataStore {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z0-9_]{1,64}");
    private static final String TENANT_COLUMN = "tenant_id";
    private static final int DELETE_BATCH = 1000;
    private static final int CHECKPOINT_ROWS = 5000;
    private static final Set<String> INTEGER_TYPES = Set.of("tinyint", "smallint", "mediumint", "int", "bigint");
    private static final Set<String> BINARY_TYPES = Set.of(
        "binary", "varbinary", "tinyblob", "blob", "mediumblob", "longblob", "bit");
    private static final String JSON_TYPE = "json";
    private static final String JSON_NAME_SUFFIX = "_json";

    private static final String TABLES_SQL = """
        SELECT c.TABLE_NAME, c.COLUMN_NAME, c.DATA_TYPE, k.ORDINAL_POSITION AS KEY_POSITION
        FROM information_schema.COLUMNS c
        JOIN information_schema.TABLES t
          ON t.TABLE_SCHEMA = c.TABLE_SCHEMA AND t.TABLE_NAME = c.TABLE_NAME AND t.TABLE_TYPE = 'BASE TABLE'
        LEFT JOIN information_schema.KEY_COLUMN_USAGE k
          ON k.TABLE_SCHEMA = c.TABLE_SCHEMA AND k.TABLE_NAME = c.TABLE_NAME
         AND k.COLUMN_NAME = c.COLUMN_NAME AND k.CONSTRAINT_NAME = 'PRIMARY'
        WHERE c.TABLE_SCHEMA = DATABASE()
        ORDER BY c.TABLE_NAME, c.ORDINAL_POSITION
        """;

    private final String name;
    private final Supplier<DataSource> dataSource;
    private final TenantTablePolicy policy;
    private final ObjectMapper objectMapper;
    private final ArchiveValueMasker masker;

    public JdbcTenantDataStore(String name, Supplier<DataSource> dataSource, TenantTablePolicy policy,
                               ObjectMapper objectMapper) {
        this.name = name;
        this.dataSource = dataSource;
        this.policy = policy;
        this.objectMapper = objectMapper;
        this.masker = new ArchiveValueMasker(objectMapper);
    }

    @Override
    public String name() {
        return name;
    }

    @Override
    public List<TenantDataItem> archive(String tenantId, TenantArchiveSink sink, Runnable checkpoint)
        throws Exception {
        try (Connection connection = dataSource.get().getConnection()) {
            // 全部表读自同一个一致性快照，跨表引用不会错位
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            try {
                List<TenantDataItem> items = new ArrayList<>();
                for (TenantTable table : tenantTables(connection)) {
                    checkpoint.run();
                    items.add(archiveTable(connection, table, tenantId, sink, checkpoint));
                }
                return items;
            } finally {
                connection.rollback();
            }
        }
    }

    @Override
    public List<TenantDataResidual> erase(String tenantId, Runnable checkpoint) throws Exception {
        try (Connection connection = dataSource.get().getConnection()) {
            List<TenantDataResidual> residuals = new ArrayList<>();
            for (TenantTable table : tenantTables(connection)) {
                if (policy.retained().containsKey(table.name())) {
                    continue;
                }
                deleteRows(connection, table, tenantId, checkpoint);
                residuals.add(new TenantDataResidual(name, table.name(), TenantDataDisposition.ERASE,
                    countRows(connection, table, tenantId), null));
            }
            return residuals;
        }
    }

    /** 没有租户列又未登记归属的表：不会被归档或擦除，必须让人看到。 */
    @Override
    public List<String> uncovered() {
        try (Connection connection = dataSource.get().getConnection()) {
            return loadTables(connection).values().stream()
                .filter(table -> selector(table) == null)
                .map(TenantTable::name)
                .filter(table -> !policy.global().contains(table))
                .map(table -> name + " 库的表 " + table + " 没有租户归属信息，未处理")
                .toList();
        } catch (SQLException e) {
            throw new IllegalStateException("failed to inspect tables of " + name, e);
        }
    }

    private List<TenantTable> tenantTables(Connection connection) throws SQLException {
        return loadTables(connection).values().stream()
            .filter(table -> !policy.platformEvidence().contains(table.name()))
            .filter(table -> selector(table) != null)
            .toList();
    }

    private TenantDataItem archiveTable(Connection connection, TenantTable table, String tenantId,
                                        TenantArchiveSink sink, Runnable checkpoint) throws Exception {
        String reason = policy.retained().get(table.name());
        TenantDataDisposition disposition = reason == null
            ? TenantDataDisposition.ERASE : TenantDataDisposition.RETAIN;
        Selector selector = selector(table);
        String order = String.join(", ", table.orderColumns().stream().map(JdbcTenantDataStore::quote).toList());
        String sql = "SELECT * FROM " + quote(table.name()) + " WHERE " + selector.condition()
            + " ORDER BY " + order;
        try (PreparedStatement statement = connection.prepareStatement(
            sql, ResultSet.TYPE_FORWARD_ONLY, ResultSet.CONCUR_READ_ONLY)) {
            // MySQL 驱动的逐行流式读取，避免大表整体进内存
            statement.setFetchSize(Integer.MIN_VALUE);
            selector.bind(statement, tenantId);
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next()) {
                    return TenantDataItem.empty(name, table.name(), disposition, reason);
                }
                long[] count = {0};
                TenantArchiveSink.WrittenEntry entry = sink.write(name + "/" + table.name() + ".jsonl",
                    out -> count[0] = writeRows(table, rows, out, checkpoint));
                return new TenantDataItem(name, table.name(), disposition,
                    count[0], entry.bytes(), entry.sha256(), reason);
            }
        }
    }

    private long writeRows(TenantTable table, ResultSet rows, OutputStream out, Runnable checkpoint)
        throws IOException {
        long count = 0;
        try {
            do {
                try (JsonGenerator json = objectMapper.getFactory().createGenerator(out)) {
                    json.disable(JsonGenerator.Feature.AUTO_CLOSE_TARGET);
                    json.writeStartObject();
                    for (Column column : table.columns()) {
                        json.writeFieldName(column.name());
                        writeValue(json, table.name(), column, rows);
                    }
                    json.writeEndObject();
                }
                out.write('\n');
                if (++count % CHECKPOINT_ROWS == 0) {
                    checkpoint.run();
                }
            } while (rows.next());
            return count;
        } catch (SQLException e) {
            throw new IOException("failed to read table " + table.name(), e);
        }
    }

    private void writeValue(JsonGenerator json, String table, Column column, ResultSet rows)
        throws SQLException, IOException {
        String type = column.type();
        if (INTEGER_TYPES.contains(type)) {
            long value = rows.getLong(column.name());
            if (rows.wasNull()) {
                json.writeNull();
            } else {
                json.writeNumber(value);
            }
            return;
        }
        if (BINARY_TYPES.contains(type)) {
            byte[] value = rows.getBytes(column.name());
            if (value == null) {
                json.writeNull();
            } else {
                json.writeBinary(value);
            }
            return;
        }
        String value = rows.getString(column.name());
        if (value == null) {
            json.writeNull();
        } else if (policy.secretColumn(table, column.name())) {
            json.writeString(value.isEmpty() ? value : ArchiveValueMasker.MASK);
        } else if (policy.secretJsonColumn(table, column.name())) {
            json.writeString(masker.maskJson(value, true));
        } else if (JSON_TYPE.equals(type) || column.name().endsWith(JSON_NAME_SUFFIX)) {
            json.writeString(masker.maskJson(value, false));
        } else {
            json.writeString(value);
        }
    }

    private void deleteRows(Connection connection, TenantTable table, String tenantId, Runnable checkpoint)
        throws SQLException {
        Selector selector = selector(table);
        String sql = "DELETE FROM " + quote(table.name()) + " WHERE " + selector.condition()
            + " LIMIT " + DELETE_BATCH;
        int deleted;
        do {
            checkpoint.run();
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                selector.bind(statement, tenantId);
                deleted = statement.executeUpdate();
            }
        } while (deleted == DELETE_BATCH);
    }

    private long countRows(Connection connection, TenantTable table, String tenantId) throws SQLException {
        Selector selector = selector(table);
        try (PreparedStatement statement = connection.prepareStatement(
            "SELECT COUNT(*) FROM " + quote(table.name()) + " WHERE " + selector.condition())) {
            selector.bind(statement, tenantId);
            try (ResultSet rows = statement.executeQuery()) {
                rows.next();
                return rows.getLong(1);
            }
        }
    }

    private Map<String, TenantTable> loadTables(Connection connection) throws SQLException {
        Map<String, TenantTable> tables = new LinkedHashMap<>();
        try (PreparedStatement statement = connection.prepareStatement(TABLES_SQL);
             ResultSet rows = statement.executeQuery()) {
            while (rows.next()) {
                TenantTable table = tables.computeIfAbsent(rows.getString("TABLE_NAME"), TenantTable::new);
                String column = rows.getString("COLUMN_NAME");
                table.columns().add(new Column(column, rows.getString("DATA_TYPE").toLowerCase()));
                int keyPosition = rows.getInt("KEY_POSITION");
                if (keyPosition > 0) {
                    table.primaryKey().put(keyPosition, column);
                }
            }
        }
        return tables;
    }

    /**
     * 归属条件。列的排序规则不分大小写，只用 {@code =} 会连带命中仅大小写不同的另一个租户，
     * 故再加一次按字节比较；前一个条件保留是为了走索引。转换必须作用在列上：只转换参数时，
     * MySQL 会用第一个等式的常量替换掉列，使第二个条件恒真。
     */
    private Selector selector(TenantTable table) {
        for (TenantTablePolicy.KeyedTable keyed : policy.keyed()) {
            if (keyed.table().equals(table.name())) {
                return keyed.separator() == null
                    ? Selector.equality(keyed.column()) : Selector.prefix(keyed.column(), keyed.separator());
            }
        }
        boolean tenantScoped = table.columns().stream().anyMatch(column -> TENANT_COLUMN.equals(column.name()));
        return tenantScoped ? Selector.equality(TENANT_COLUMN) : null;
    }

    private static String quote(String identifier) {
        if (!IDENTIFIER.matcher(identifier).matches()) {
            throw new IllegalStateException("unexpected sql identifier: " + identifier);
        }
        return "`" + identifier + "`";
    }

    private record Column(String name, String type) {
    }

    private record TenantTable(String name, List<Column> columns, Map<Integer, String> primaryKey) {
        private TenantTable(String name) {
            this(name, new ArrayList<>(), new TreeMap<>());
        }

        /** 固定行序是摘要可复现的前提；没有主键时按全部列排序。 */
        private List<String> orderColumns() {
            return primaryKey.isEmpty()
                ? columns.stream().map(Column::name).toList() : List.copyOf(primaryKey.values());
        }
    }

    private record Selector(String condition, String separator) {

        private static Selector equality(String column) {
            return new Selector(quote(column) + " = ? AND CAST(" + quote(column)
                + " AS BINARY) = CAST(? AS BINARY)", null);
        }

        private static Selector prefix(String column, String separator) {
            return new Selector(quote(column) + " LIKE ? ESCAPE '!' AND LEFT(" + quote(column)
                + ", CHAR_LENGTH(?)) = CAST(? AS BINARY)", separator);
        }

        private void bind(PreparedStatement statement, String tenantId) throws SQLException {
            if (separator == null) {
                statement.setString(1, tenantId);
                statement.setString(2, tenantId);
                return;
            }
            String prefix = tenantId + separator;
            // 租户编码只含字母、数字、下划线和短横线，LIKE 通配符里只需转义下划线
            statement.setString(1, prefix.replace("_", "!_") + "%");
            statement.setString(2, prefix);
            statement.setString(3, prefix);
        }
    }
}
