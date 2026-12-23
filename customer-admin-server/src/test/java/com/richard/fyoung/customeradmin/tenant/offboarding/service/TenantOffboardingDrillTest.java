package com.richard.fyoung.customeradmin.tenant.offboarding.service;

import com.alibaba.nacos.api.NacosFactory;
import com.alibaba.nacos.api.config.ConfigService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customeradmin.billing.service.UsageAggregationService;
import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.governance.change.dto.GovernedChangeVO;
import com.richard.fyoung.customeradmin.governance.change.service.GovernedChangeService;
import com.richard.fyoung.customeradmin.tenant.dto.TenantSaveRequest;
import com.richard.fyoung.customeradmin.tenant.offboarding.data.TenantTablePolicy;
import com.richard.fyoung.customeradmin.tenant.offboarding.dto.TenantOffboardingVO;
import com.richard.fyoung.customeradmin.tenant.service.TenantService;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkSchemaMigrator;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import io.minio.BucketExistsArgs;
import io.minio.ListObjectsArgs;
import io.minio.MakeBucketArgs;
import io.minio.MinioClient;
import io.minio.PutObjectArgs;
import io.minio.RemoveBucketArgs;
import io.minio.RemoveObjectArgs;
import io.minio.Result;
import io.minio.messages.Item;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import redis.clients.jedis.Jedis;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 单租户退租演练：完整后台应用上下文 + 真实 MySQL 两库、MinIO、Redis，Nacos 可达时一并覆盖。
 *
 * <p>每张带租户归属的表都造数，并放入三个容易误伤的相邻租户：仅大小写不同、编码是目标的延长、
 * 把下划线当通配符时会命中。全部资源使用随机名称，结束后清理。</p>
 */
@SpringBootTest
@ActiveProfiles("dev")
@DirtiesContext
class TenantOffboardingDrillTest {

    private static final String MYSQL_URL_OPTIONS =
        "?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai&allowPublicKeyRetrieval=true";
    private static final String MYSQL_USER = System.getenv().getOrDefault("ADMIN_MYSQL_USERNAME", "root");
    private static final String MYSQL_PASSWORD = System.getenv().getOrDefault("ADMIN_MYSQL_PASSWORD", "root");
    private static final String REDIS_PASSWORD = System.getenv().getOrDefault("ADMIN_REDIS_PASSWORD", "");
    private static final String MINIO_ENDPOINT =
        System.getenv().getOrDefault("MINIO_ENDPOINT", "http://127.0.0.1:9000");
    /** 不用 localhost：它可能先解析到容器没有监听的 IPv6 地址。 */
    private static final String HOST = "127.0.0.1";
    private static final String GROUP = "DEFAULT_GROUP";
    private static final long MAKER = 1L;
    private static final long CHECKER = 2L;

    private static final String RUN = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
    private static final String ADMIN_DB = "offboard_admin_" + RUN;
    private static final String CUSTOMER_DB = "offboard_cw_" + RUN;
    private static final String SESSION_PREFIX = "offboard-" + RUN + "-";
    private static final String COUNTER_PREFIX = "offboard-counter-" + RUN + ":";
    private static final String ADMIN_BUCKET = "offboard-admin-" + RUN;
    private static final String CUSTOMER_BUCKET = "offboard-customer-" + RUN;
    private static final String WORKSPACE_BUCKET = "offboard-workspace-" + RUN;
    private static final String ARCHIVE_BUCKET = "offboard-archive-" + RUN;
    private static final String RUNTIME_DATA_ID = "offboard-runtime-" + RUN;
    private static final String ACCESS_DATA_ID = "offboard-access-" + RUN;

    private static final String TENANT = "acme_" + RUN;
    private static final List<String> NEIGHBOURS = List.of(TENANT.toUpperCase(), TENANT + "2", "acmex" + RUN);

    /** 对象存储落在不分大小写的文件系统上时，仅大小写不同的键会互相覆盖，故对象部分不放大写租户。 */
    private static final List<String> OBJECT_NEIGHBOURS = List.of(TENANT + "2", "acmex" + RUN);

    private static boolean prepared;
    private static boolean nacosAvailable;
    private static MinioClient minio;
    private static ConfigService nacos;

    private final ObjectMapper json = new ObjectMapper();

    @Autowired
    private TenantService tenantService;
    @Autowired
    private TenantOffboardingService offboardingService;
    @Autowired
    private TenantOffboardingWorker worker;
    @Autowired
    private GovernedChangeService governedChangeService;
    @Autowired
    private UsageAggregationService aggregationService;

    private SingleConnectionDataSource adminSource;
    private SingleConnectionDataSource customerSource;
    private JdbcTemplate adminJdbc;
    private JdbcTemplate customerJdbc;
    private SyntheticTenantRows adminRows;
    private SyntheticTenantRows customerRows;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> url(ADMIN_DB));
        registry.add("spring.datasource.username", () -> MYSQL_USER);
        registry.add("spring.datasource.password", () -> MYSQL_PASSWORD);
        registry.add("admin.mysql.database-name", () -> ADMIN_DB);
        registry.add("admin.redis.host", () -> HOST);
        registry.add("spring.data.redis.host", () -> HOST);
        registry.add("admin.tenant-offboarding.customer-redis.host", () -> HOST);
        registry.add("admin.customer-work-db.host", () -> HOST);
        registry.add("admin.customer-work-db.port", () -> 3306);
        registry.add("admin.customer-work-db.database", () -> CUSTOMER_DB);
        registry.add("admin.customer-work-db.username", () -> MYSQL_USER);
        registry.add("admin.customer-work-db.password", () -> MYSQL_PASSWORD);
        registry.add("customer-work.attachment.storage.minio.bucket", () -> ADMIN_BUCKET);
        registry.add("admin.vibecoding.workspace.bucket", () -> WORKSPACE_BUCKET);
        registry.add("admin.billing.aggregation.enabled", () -> true);
        registry.add("admin.slo.automation.enabled", () -> false);
        registry.add("admin.tenant-offboarding.worker-enabled", () -> false);
        registry.add("admin.tenant-offboarding.archive-bucket", () -> ARCHIVE_BUCKET);
        registry.add("admin.tenant-offboarding.customer-attachment-bucket", () -> CUSTOMER_BUCKET);
        registry.add("admin.tenant-offboarding.customer-redis.session-key-prefix", () -> SESSION_PREFIX);
        registry.add("admin.tenant-offboarding.customer-redis.counter-key-prefix", () -> COUNTER_PREFIX);
        registry.add("admin.tenant-offboarding.erase-quiet-period-minutes", () -> 0);
        registry.add("admin.tenant-offboarding.max-attempts", () -> 1);
        registry.add("admin.runtime-publish.nacos.enabled", () -> nacosAvailable);
        registry.add("admin.runtime-publish.nacos.server-addr", () -> HOST + ":8848");
        registry.add("admin.runtime-publish.nacos.namespace", () -> "");
        registry.add("admin.runtime-publish.nacos.data-id", () -> RUNTIME_DATA_ID);
        registry.add("admin.runtime-publish.nacos.register-enabled", () -> false);
        registry.add("admin.tenant.access-publish.data-id", () -> ACCESS_DATA_ID);
    }

    @BeforeAll
    static void prepare() throws Exception {
        assumeTrue(reachable(3306), "MySQL 不可达，跳过退租演练");
        assumeTrue(reachable(6379), "Redis 不可达，跳过退租演练");
        assumeTrue(reachable(9000), "MinIO 不可达，跳过退租演练");
        assumeTrue(reachable(8848), "Nacos 不可达，跳过退租演练");
        prepared = true;
        JdbcTemplate root = jdbc("");
        root.execute("CREATE DATABASE " + ADMIN_DB + " DEFAULT CHARSET utf8mb4 COLLATE utf8mb4_unicode_ci");
        root.execute("CREATE DATABASE " + CUSTOMER_DB + " DEFAULT CHARSET utf8mb4 COLLATE utf8mb4_unicode_ci");
        Flyway.configure().dataSource(url(ADMIN_DB), MYSQL_USER, MYSQL_PASSWORD)
            .locations("classpath:db/migration").placeholderReplacement(false).load().migrate();
        new CustomerWorkSchemaMigrator(jdbc(CUSTOMER_DB).getDataSource()).afterPropertiesSet();

        minio = MinioClient.builder().endpoint(MINIO_ENDPOINT)
            .credentials(System.getenv().getOrDefault("MINIO_ACCESS_KEY", "minioadmin"),
                System.getenv().getOrDefault("MINIO_SECRET_KEY", "minioadmin")).build();
        for (String bucket : List.of(ADMIN_BUCKET, CUSTOMER_BUCKET, WORKSPACE_BUCKET)) {
            minio.makeBucket(MakeBucketArgs.builder().bucket(bucket).build());
        }
        nacosAvailable = reachable(8848);
        if (nacosAvailable) {
            nacos = NacosFactory.createConfigService(HOST + ":8848");
        }
    }

    @AfterAll
    static void cleanUp() throws Exception {
        if (!prepared) {
            return;
        }
        JdbcTemplate root = jdbc("");
        root.execute("DROP DATABASE IF EXISTS " + ADMIN_DB);
        root.execute("DROP DATABASE IF EXISTS " + CUSTOMER_DB);
        for (String bucket : List.of(ADMIN_BUCKET, CUSTOMER_BUCKET, WORKSPACE_BUCKET, ARCHIVE_BUCKET)) {
            if (minio.bucketExists(BucketExistsArgs.builder().bucket(bucket).build())) {
                for (String key : objects(bucket)) {
                    minio.removeObject(RemoveObjectArgs.builder().bucket(bucket).object(key).build());
                }
                minio.removeBucket(RemoveBucketArgs.builder().bucket(bucket).build());
            }
        }
        try (Jedis jedis = redis()) {
            redisKeys(jedis).forEach(jedis::del);
        }
        if (nacos != null) {
            for (String tenant : allTenants()) {
                nacos.removeConfig(runtimeDataId(tenant), GROUP);
                nacos.removeConfig(ACCESS_DATA_ID + "-tenant-" + tenant, GROUP);
            }
            nacos.shutDown();
        }
    }

    @BeforeEach
    void setUp() {
        adminSource = new SingleConnectionDataSource(url(ADMIN_DB), MYSQL_USER, MYSQL_PASSWORD, true);
        customerSource = new SingleConnectionDataSource(url(CUSTOMER_DB), MYSQL_USER, MYSQL_PASSWORD, true);
        adminJdbc = new JdbcTemplate(adminSource);
        customerJdbc = new JdbcTemplate(customerSource);
        // 客服端以 MySQL 保存会话时由框架自建，迁移里没有
        customerJdbc.execute("CREATE TABLE IF NOT EXISTS agentscope_sessions (session_id VARCHAR(255) NOT NULL, "
            + "state_key VARCHAR(255) NOT NULL, state_data LONGTEXT NOT NULL, PRIMARY KEY (session_id, state_key)) "
            + "DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci");
        adminRows = new SyntheticTenantRows(adminJdbc, TenantTablePolicy.admin());
        customerRows = new SyntheticTenantRows(customerJdbc, TenantTablePolicy.customerWork());
        adminRows.relaxChecks();
        customerRows.relaxChecks();
        TenantContext.set(TenantContext.DEFAULT);
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
        adminSource.destroy();
        customerSource.destroy();
    }

    @Test
    void offboarding_shouldDeliverEverythingThenEraseOnlyThatTenant() throws Exception {
        Long id = createTenant();
        seedAllStores();
        LocalDate billingDate = seedBillableCall();

        // 一、未退租不能归档；退租后立即不可访问
        assertThrows(BizException.class, () -> offboardingService.startArchive(id, MAKER, "maker"));
        tenantService.delete(id);
        assertThrows(BizException.class, () -> tenantService.requireAccessibleSnapshot(TENANT));
        awaitAccessRevocation(id);

        // 二、归档内容与源数据逐表一致，且不含凭据明文
        Map<String, List<String>> neighboursBefore = neighbourRows();
        TenantOffboardingVO first = archive(id);
        Map<String, byte[]> entries = download(id, first);
        assertArchiveComplete(entries);

        // 三、没有客户报回的摘要不能申请擦除；账单未归集也不能
        assertThrows(BizException.class, () -> offboardingService.applyErase(id, "合同终止", MAKER, "maker"));
        assertThrows(BizException.class, () -> offboardingService.confirmDelivery(id, "0".repeat(64), "maker"));
        TenantOffboardingVO delivered =
            offboardingService.confirmDelivery(id, first.getArchiveSha256().toUpperCase(), "maker");
        assertEquals(List.of(billingDate + " 的账单尚未归集，请先在计费管理中归集"), delivered.getEraseBlockers());
        aggregationService.aggregate(billingDate);
        assertTrue(offboardingService.view(id).getEraseBlockers().isEmpty());

        // 四、批准前又写入一行：归档失效，且一条都没有删
        Map<String, List<String>> tenantBefore = tenantRows(TENANT);
        customerRows.insert("cw_chat_message", TENANT);
        applyAndApprove(id);
        worker.dispatchSafely();
        TenantOffboardingVO stale = offboardingService.view(id);
        assertEquals("ARCHIVE_STALE", stale.getStatus());
        assertTrue(stale.getLastError().contains("customer-work/cw_chat_message"), stale.getLastError());
        Map<String, List<String>> tenantAfterStale = tenantRows(TENANT);
        tenantBefore.forEach((table, rows) -> assertTrue(tenantAfterStale.get(table).containsAll(rows), table));
        assertEquals(6, redisKeyCount(TENANT));

        // 五、重新归档；归档后旧记录被保留期清理掉一部分，不影响擦除
        customerRows.insert("cw_fact_log", TENANT);
        TenantOffboardingVO second = archive(id);
        assertFalse(second.getTaskId().equals(first.getTaskId()));
        offboardingService.confirmDelivery(id, second.getArchiveSha256(), "maker");
        assertEquals(1, customerJdbc.update(
            "DELETE FROM cw_fact_log WHERE BINARY tenant_id = ? ORDER BY id LIMIT 1", TENANT));
        assertEquals(1, customerRows.rows("cw_fact_log", TENANT).size());

        // 六、擦除中途失败：停在失败状态，修复后从头重跑仍能完成
        adminJdbc.execute("CREATE TRIGGER block_erase BEFORE DELETE ON ai_mcp FOR EACH ROW "
            + "SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT = 'drill failure'");
        applyAndApprove(id);
        worker.dispatchSafely();
        TenantOffboardingVO failed = offboardingService.view(id);
        assertEquals("ERASE_FAILED", failed.getStatus());
        assertNull(failed.getReceiptJson());
        assertThrows(BizException.class, () -> offboardingService.startArchive(id, MAKER, "maker"),
            "已经开始删除的租户不能再归档出一个残缺的包");
        adminJdbc.execute("DROP TRIGGER block_erase");
        offboardingService.retry(id);
        worker.dispatchSafely();

        // 七、目标租户清空，相邻租户一行未动，回执可核验
        TenantOffboardingVO erased = offboardingService.view(id);
        assertEquals("ERASED", erased.getStatus(), erased.getLastError());
        assertTenantErased();
        assertEquals(neighboursBefore, neighbourRows());
        assertNeighbourObjectsKept();
        assertReceipt(erased, second);

        // 八、账单冻结，擦除后重新归集不会清零
        aggregationService.aggregate(billingDate);
        assertEquals(1, adminJdbc.queryForObject("SELECT COUNT(*) FROM cw_tenant_usage_daily "
            + "WHERE tenant_id = ? AND stat_date = ?", Integer.class, TENANT, billingDate));

        // 九、归档到期后立即不能下载，并从对象存储删除
        adminJdbc.update("UPDATE sys_tenant_offboarding_task SET archive_expires_at_ms = 1 WHERE id = ?",
            erased.getTaskId());
        assertThrows(BizException.class, () -> offboardingService.download(id));
        worker.dispatchSafely();
        assertFalse(objects(ARCHIVE_BUCKET).contains(TENANT + "/" + erased.getTaskId() + ".zip"));
        assertThrows(BizException.class, () -> tenantService.requireAccessibleSnapshot(TENANT));
        assertThrows(BizException.class, this::createTenant, "编码不可复用");
    }

    private Long createTenant() {
        TenantSaveRequest request = new TenantSaveRequest();
        request.setTenantCode(TENANT);
        request.setTenantName("退租演练");
        request.setContactName("张三");
        request.setContactPhone("13800000000");
        return tenantService.create(request);
    }

    private void seedAllStores() throws Exception {
        for (String tenant : allTenants()) {
            adminRows.insertInto(tenant);
            customerRows.insertInto(tenant);
            if (TENANT.equals(tenant) || OBJECT_NEIGHBOURS.contains(tenant)) {
                seedObjects(tenant);
            }
            try (Jedis jedis = redis()) {
                jedis.set(SESSION_PREFIX + tenant + "/u1/s1:agent_state", "{\"messages\":1}");
                jedis.rpush(SESSION_PREFIX + tenant + "/u1/s1:memory:list", "a", "b");
                jedis.sadd(SESSION_PREFIX + tenant + "/u1/s1:_keys", "agent_state", "memory");
                jedis.hset(SESSION_PREFIX + tenant + "/u1/s1:meta", "version", "3");
                jedis.set(COUNTER_PREFIX + "quota:" + tenant + ":day:1", "9");
                jedis.setex("admin:chat:messages:" + tenant + "::s1", 600, "[]");
            }
            if (nacosAvailable) {
                assertTrue(nacos.publishConfig(runtimeDataId(tenant), GROUP, "{\"tenant\":\"" + tenant + "\"}"));
            }
        }
    }

    private void seedObjects(String tenant) throws Exception {
        adminJdbc.update("UPDATE ai_chat_attachment SET storage_path = ? WHERE BINARY tenant_id = ?",
            attachmentKey(tenant), tenant);
        customerJdbc.update("UPDATE cw_chat_attachment SET storage_path = ? WHERE BINARY tenant_id = ?",
            attachmentKey(tenant), tenant);
        customerJdbc.update("UPDATE cw_user SET avatar_url = ? WHERE BINARY tenant_id = ?",
            "/api/avatars/" + avatarKey(tenant), tenant);
        put(ADMIN_BUCKET, attachmentKey(tenant), "admin " + tenant);
        put(CUSTOMER_BUCKET, attachmentKey(tenant), "customer " + tenant);
        put(CUSTOMER_BUCKET, avatarKey(tenant), "avatar " + tenant);
        put(WORKSPACE_BUCKET, workspaceKey(tenant), "workspace " + tenant);
    }

    /** 昨天的一次真实计费调用；造数工具生成的分段类别不是 MODEL，不参与结算。 */
    private LocalDate seedBillableCall() {
        LocalDate date = LocalDate.now(ZoneId.of("Asia/Shanghai")).minusDays(1);
        long at = date.atTime(12, 0).atZone(ZoneId.of("Asia/Shanghai")).toInstant().toEpochMilli();
        customerJdbc.update("INSERT INTO cw_agent_call_log (tenant_id, start_time, end_time) VALUES (?, ?, ?)",
            TENANT, at, at + 10);
        Long callId = customerJdbc.queryForObject("SELECT MAX(id) FROM cw_agent_call_log", Long.class);
        customerJdbc.update("INSERT INTO cw_agent_call_segment (tenant_id, call_log_id, seq, kind, start_time, "
            + "provider, model_name, input_tokens, output_tokens, cost_status, cost_amount, cost_currency) "
            + "VALUES (?, ?, 1, 'MODEL', ?, 'openai', 'gpt-4o', 10, 5, 'SETTLED', 0.5, 'CNY')", TENANT, callId, at);
        return date;
    }

    private TenantOffboardingVO archive(Long id) {
        offboardingService.startArchive(id, MAKER, "maker");
        worker.dispatchSafely();
        TenantOffboardingVO view = offboardingService.view(id);
        assertEquals("ARCHIVED", view.getStatus(), view.getLastError());
        assertTrue(view.isArchiveAvailable());
        return view;
    }

    private Map<String, byte[]> download(Long id, TenantOffboardingVO archived) throws Exception {
        TenantOffboardingService.ArchiveDownload download = offboardingService.download(id);
        byte[] content;
        try (InputStream in = download.content()) {
            content = in.readAllBytes();
        }
        assertEquals(archived.getArchiveBytes(), content.length);
        assertEquals(archived.getArchiveSha256(), sha256(content));
        assertEquals(1, offboardingService.view(id).getDownloadCount());
        Map<String, byte[]> entries = new TreeMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                entries.put(entry.getName(), zip.readAllBytes());
            }
        }
        return entries;
    }

    private void assertArchiveComplete(Map<String, byte[]> entries) throws Exception {
        for (SyntheticTenantRows rows : List.of(adminRows, customerRows)) {
            String store = rows == adminRows ? "admin" : "customer-work";
            for (String table : rows.tables()) {
                byte[] content = entries.get(store + "/" + table + ".jsonl");
                assertNotNull(content, "归档缺少 " + store + "." + table);
                assertEquals(rows.rows(table, TENANT).size(), lines(content).size(),
                    () -> store + "." + table + ": " + new String(content, StandardCharsets.UTF_8));
            }
        }
        JsonNode message = json.readTree(lines(entries.get("customer-work/cw_chat_message.jsonl")).get(0));
        Map<String, Object> source = customerJdbc.queryForMap(
            "SELECT id, content FROM cw_chat_message WHERE BINARY tenant_id = ?", TENANT);
        assertEquals(source.get("content"), message.path("content").asText());
        assertEquals(((Number) source.get("id")).longValue(), message.path("id").asLong());

        String all = entries.values().stream().map(bytes -> new String(bytes, StandardCharsets.UTF_8))
            .collect(Collectors.joining());
        assertFalse(all.contains(SyntheticTenantRows.SECRET), "归档中不得出现凭据明文");
        assertTrue(all.contains("***MASKED***"));
        NEIGHBOURS.forEach(tenant -> assertFalse(all.contains(tenant), "归档混入了其他租户 " + tenant));

        for (String[] expected : new String[][] {
            {"admin-attachments", "admin " + TENANT}, {"customer-attachments", "customer " + TENANT},
            {"customer-avatars", "avatar " + TENANT}, {"vibecoding-workspaces", "workspace " + TENANT}}) {
            String directory = "objects/" + expected[0] + "/";
            assertTrue(entries.containsKey(directory + "index.jsonl"), () -> directory + " 不在归档中，清单：" + new String(entries.get("manifest.json"), StandardCharsets.UTF_8)
                    .lines().filter(line -> line.contains("vibecoding") || line.contains("对象")).toList());
            JsonNode index = json.readTree(lines(entries.get(directory + "index.jsonl")).get(0));
            byte[] file = entries.get(directory + index.path("file").asText());
            assertEquals(expected[1], new String(file, StandardCharsets.UTF_8));
            assertEquals(sha256(file), index.path("sha256").asText());
        }
        assertEquals(4, lines(entries.get("redis/session-state.jsonl")).size());

        JsonNode manifest = json.readTree(entries.get("manifest.json"));
        assertEquals(TENANT, manifest.path("tenantId").asText());
        for (JsonNode item : manifest.path("items")) {
            byte[] content = entries.get(item.path("store").asText() + "/" + item.path("name").asText() + ".jsonl");
            if (content != null) {
                assertEquals(sha256(content), item.path("sha256").asText());
            }
        }
        List<String> uncovered = new ArrayList<>();
        manifest.path("uncovered").forEach(node -> uncovered.add(node.asText()));
        assertTrue(uncovered.stream().noneMatch(line -> line.contains("没有租户归属信息")), uncovered.toString());
    }

    private void applyAndApprove(Long id) {
        GovernedChangeVO change = offboardingService.applyErase(id, "合同终止", MAKER, "maker");
        assertThrows(BizException.class, () -> offboardingService.applyErase(id, "换个理由再提交", MAKER, "maker"));
        assertThrows(BizException.class,
            () -> governedChangeService.approve(change.id(), MAKER, "maker", "自己批自己"));
        governedChangeService.approve(change.id(), CHECKER, "checker", "已核对交付记录");
        assertEquals("ERASING", offboardingService.view(id).getStatus());
    }

    private void assertTenantErased() throws Exception {
        TenantTablePolicy policy = TenantTablePolicy.admin();
        adminRows.allRows(TENANT).forEach((table, rows) ->
            assertEquals(policy.retained().containsKey(table), !rows.isEmpty(), "admin." + table));
        customerRows.allRows(TENANT).forEach((table, rows) -> assertTrue(rows.isEmpty(), "customer-work." + table));
        assertEquals(0, redisKeyCount(TENANT));
        assertFalse(objects(ADMIN_BUCKET).contains(attachmentKey(TENANT)));
        assertFalse(objects(CUSTOMER_BUCKET).contains(attachmentKey(TENANT)));
        assertFalse(objects(CUSTOMER_BUCKET).contains(avatarKey(TENANT)));
        assertFalse(objects(WORKSPACE_BUCKET).contains(workspaceKey(TENANT)));
        Map<String, Object> tenant = adminJdbc.queryForMap("SELECT * FROM sys_tenant WHERE tenant_code = ?", TENANT);
        assertEquals("TERMINATED", tenant.get("status"));
        assertNull(tenant.get("contact_name"));
        assertNull(tenant.get("contact_phone"));
        if (nacosAvailable) {
            assertNull(nacos.getConfig(runtimeDataId(TENANT), GROUP, 3000));
            assertTrue(nacos.getConfig(ACCESS_DATA_ID + "-tenant-" + TENANT, GROUP, 3000).contains("TERMINATED"),
                "撤权快照必须保留，客服端据此继续拒绝访问");
        }
    }

    private void assertNeighbourObjectsKept() throws Exception {
        for (String tenant : NEIGHBOURS) {
            if (OBJECT_NEIGHBOURS.contains(tenant)) {
                assertTrue(objects(ADMIN_BUCKET).contains(attachmentKey(tenant)), tenant);
                assertTrue(objects(CUSTOMER_BUCKET).containsAll(List.of(attachmentKey(tenant), avatarKey(tenant))));
                assertTrue(objects(WORKSPACE_BUCKET).contains(workspaceKey(tenant)), tenant);
            }
            assertEquals(6, redisKeyCount(tenant), tenant);
            if (nacosAvailable) {
                assertNotNull(nacos.getConfig(runtimeDataId(tenant), GROUP, 3000), tenant);
            }
        }
    }

    private void assertReceipt(TenantOffboardingVO erased, TenantOffboardingVO archive) throws Exception {
        assertEquals(sha256(erased.getReceiptJson().getBytes(StandardCharsets.UTF_8)), erased.getReceiptSha256());
        JsonNode receipt = json.readTree(erased.getReceiptJson());
        assertEquals(archive.getArchiveSha256(), receipt.path("archive").path("sha256").asText());
        assertFalse(receipt.path("uncovered").isEmpty());
        for (JsonNode item : receipt.path("items")) {
            if (item.path("residualCount").isNull()) {
                // 没有复查数字的项必须写明原因，不能默认当作已删净
                assertFalse(item.path("note").asText("").isBlank(), item.toString());
            } else {
                assertEquals(0, item.path("residualCount").asInt(), item.toString());
            }
        }
        assertEquals(1, adminJdbc.queryForObject("SELECT COUNT(*) FROM ai_governance_audit_event "
                + "WHERE event_type = 'ERASE_COMPLETED' AND request_id = ?",
            Integer.class, erased.getGovernedRequestId()));
    }

    private void awaitAccessRevocation(Long id) throws Exception {
        if (!nacosAvailable) {
            return;
        }
        for (int i = 0; i < 60; i++) {
            if ("PUBLISHED".equals(tenantService.latestAccessDelivery(id).getStatus())) {
                return;
            }
            Thread.sleep(500);
        }
        throw new AssertionError("撤权快照未送达：" + tenantService.latestAccessDelivery(id));
    }

    private Map<String, List<String>> tenantRows(String tenant) {
        Map<String, List<String>> rows = new TreeMap<>();
        adminRows.allRows(tenant).forEach((table, value) -> rows.put("admin." + table, value));
        customerRows.allRows(tenant).forEach((table, value) -> rows.put("customer-work." + table, value));
        return rows;
    }

    private Map<String, List<String>> neighbourRows() {
        Map<String, List<String>> rows = new TreeMap<>();
        NEIGHBOURS.forEach(tenant -> tenantRows(tenant).forEach((table, value) -> {
            assertFalse(value.isEmpty(), tenant + " 未造数：" + table);
            rows.put(tenant + "/" + table, value);
        }));
        return rows;
    }

    private static List<String> allTenants() {
        List<String> tenants = new ArrayList<>(NEIGHBOURS);
        tenants.add(TENANT);
        return tenants;
    }

    private static String attachmentKey(String tenant) {
        return "202601/" + tenant + ".txt";
    }

    private static String avatarKey(String tenant) {
        return "202602/" + tenant + ".png";
    }

    private static String workspaceKey(String tenant) {
        return "workspaces/" + tenant + "::coder/s1.tar.gz";
    }

    private static String runtimeDataId(String tenant) {
        return RUNTIME_DATA_ID + "-tenant-" + tenant;
    }

    private static void put(String bucket, String key, String content) throws Exception {
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        minio.putObject(PutObjectArgs.builder().bucket(bucket).object(key)
            .stream(new ByteArrayInputStream(bytes), bytes.length, -1).build());
    }

    private static List<String> objects(String bucket) throws Exception {
        List<String> keys = new ArrayList<>();
        for (Result<Item> result : minio.listObjects(
            ListObjectsArgs.builder().bucket(bucket).recursive(true).build())) {
            keys.add(result.get().objectName());
        }
        return keys;
    }

    private static long redisKeyCount(String tenant) {
        try (Jedis jedis = redis()) {
            return redisKeys(jedis).stream().filter(key ->
                key.contains(SESSION_PREFIX + tenant + "/") || key.contains(":" + tenant + ":")).count();
        }
    }

    private static List<String> redisKeys(Jedis jedis) {
        // 大写的相邻租户编码不含小写的运行标识，按不区分大小写再过滤一次
        return jedis.keys("*").stream().filter(key -> key.toLowerCase().contains(RUN)).toList();
    }

    private static Jedis redis() {
        Jedis jedis = new Jedis(HOST, 6379);
        if (!REDIS_PASSWORD.isEmpty()) {
            jedis.auth(REDIS_PASSWORD);
        }
        return jedis;
    }

    private static List<String> lines(byte[] content) {
        return new String(content, StandardCharsets.UTF_8).lines().toList();
    }

    private static String sha256(byte[] content) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content));
    }

    private static String url(String database) {
        return "jdbc:mysql://" + HOST + ":3306/" + database + MYSQL_URL_OPTIONS;
    }

    private static JdbcTemplate jdbc(String database) {
        return new JdbcTemplate(new DriverManagerDataSource(url(database), MYSQL_USER, MYSQL_PASSWORD));
    }

    private static boolean reachable(int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(HOST, port), 1500);
            return true;
        } catch (IOException e) {
            return false;
        }
    }
}
