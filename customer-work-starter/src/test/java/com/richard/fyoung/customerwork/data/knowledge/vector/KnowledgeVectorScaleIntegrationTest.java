package com.richard.fyoung.customerwork.data.knowledge.vector;

import com.richard.fyoung.customerwork.core.support.MybatisTestSupport;
import com.richard.fyoung.customerwork.data.knowledge.VectorMath;
import com.richard.fyoung.customerwork.data.knowledge.mapper.KnowledgeChunkMapper;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkSchemaMigrator;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import com.zaxxer.hikari.HikariDataSource;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 用真实 MySQL 度量检索的召回与耗时，判断现有的全量扫描还能不能撑住。
 *
 * <p>默认规模很小，只守住“上限内不漏、超出上限会漏且会被统计到”。要按实际规模测量时调整系统属性，例如
 * {@code -Dknowledge.scale.chunks=50000 -Dknowledge.scale.dimensions=1024}，结果在日志里。
 * 向量是随机生成的，召回率只反映扫描是否完整，不代表真实语料的检索质量。</p>
 */
class KnowledgeVectorScaleIntegrationTest {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeVectorScaleIntegrationTest.class);
    private static final int CHUNKS = Integer.getInteger("knowledge.scale.chunks", 2_000);
    private static final int DIMENSIONS = Integer.getInteger("knowledge.scale.dimensions", 64);
    private static final int QUERIES = Integer.getInteger("knowledge.scale.queries", 20);
    private static final int TOP_K = 5;
    private static final int SCAN_BATCH = 500;
    private static final int INSERT_BATCH = 200;
    private static final String TENANT = "tenant-a";
    private static final long VERSION_ID = 1L;
    private static final long REVISION_ID = 10L;

    private final String database = "knowledge_scale_" + UUID.randomUUID().toString().replace("-", "");
    private final Random random = new Random(42);
    private JdbcTemplate server;
    private HikariDataSource serverSource;
    private HikariDataSource source;
    private KnowledgeChunkMapper mapper;
    private float[][] vectors;

    @BeforeEach
    void setUp() {
        assumeTrue(reachable(), "MySQL 不可达，跳过检索规模测试");
        serverSource = dataSource("");
        server = new JdbcTemplate(serverSource);
        server.execute("CREATE DATABASE " + database + " CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        source = dataSource(database);
        new CustomerWorkSchemaMigrator(source).afterPropertiesSet();
        mapper = MybatisTestSupport.mapper(source, KnowledgeChunkMapper.class);
        insertChunks();
    }

    @AfterEach
    void tearDown() {
        if (source != null) {
            source.close();
        }
        if (server != null) {
            server.execute("DROP DATABASE IF EXISTS " + database);
            serverSource.close();
        }
    }

    @Test
    void recall_shouldBeCompleteWithinLimitAndDropBeyondIt() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        List<float[]> queries = IntStream.range(0, QUERIES).mapToObj(index -> vector()).toList();

        double complete = measure(new MybatisVectorStore(mapper, SCAN_BATCH, CHUNKS, registry), queries, "complete");
        double truncated = measure(new MybatisVectorStore(mapper, SCAN_BATCH, CHUNKS / 2, registry), queries, "truncated");

        assertEquals(1.0d, complete, "上限之内不能漏掉任何应命中的分片");
        assertTrue(truncated < 1.0d, "只扫描一半时必然漏掉一部分");
        assertEquals(QUERIES, registry.get(MybatisVectorStore.METRIC_SEARCH)
            .tag("result", MybatisVectorStore.RESULT_TRUNCATED).timer().count(), "每次触顶都要统计到");
    }

    private double measure(MybatisVectorStore store, List<float[]> queries, String label) {
        long[] nanos = new long[queries.size()];
        int hits = 0;
        for (int i = 0; i < nanos.length; i++) {
            VectorQuery query = new VectorQuery(String.valueOf(VERSION_ID), List.of(String.valueOf(REVISION_ID)),
                queries.get(i), TOP_K, -1d);
            long start = System.nanoTime();
            List<VectorMatch> matches = TenantContext.callWith(TENANT, () -> store.search(query));
            nanos[i] = System.nanoTime() - start;
            Set<String> expected = nearest(queries.get(i));
            hits += (int) matches.stream().filter(match -> expected.contains(match.chunkId())).count();
        }
        Arrays.sort(nanos);
        double recall = hits / (double) (TOP_K * queries.size());
        log.info("knowledge scan measured: case={} chunks={} dimensions={} queries={} recallAt{}={} p50Ms={} p95Ms={}",
            label, CHUNKS, DIMENSIONS, queries.size(), TOP_K, recall,
            nanos[nanos.length / 2] / 1_000_000, nanos[(int) Math.ceil(nanos.length * 0.95) - 1] / 1_000_000);
        return recall;
    }

    /** 直接在内存里逐条比较得到的正确答案；分片主键从 1 连续递增。 */
    private Set<String> nearest(float[] query) {
        return IntStream.range(0, CHUNKS).boxed()
            .sorted(Comparator.comparingDouble((Integer index) -> -VectorMath.cosine(query, vectors[index])))
            .limit(TOP_K).map(index -> String.valueOf(index + 1)).collect(Collectors.toSet());
    }

    private void insertChunks() {
        JdbcTemplate jdbc = new JdbcTemplate(source);
        jdbc.update("INSERT INTO cw_knowledge_version (tenant_id, kb_version_id, kb_code, kb_name, dimensions, "
            + "synced_at_ms, created_at_ms, updated_at_ms, access_status) VALUES (?, ?, 'kb', 'kb', ?, 1, 1, 1, 'READY')",
            TENANT, VERSION_ID, DIMENSIONS);
        vectors = new float[CHUNKS][];
        List<Object[]> rows = new ArrayList<>();
        for (int i = 0; i < CHUNKS; i++) {
            vectors[i] = vector();
            rows.add(new Object[]{i + 1, TENANT, VERSION_ID, REVISION_ID, i, "正文", VectorCodec.encode(vectors[i]),
                DIMENSIONS});
            if (rows.size() == INSERT_BATCH || i == CHUNKS - 1) {
                jdbc.batchUpdate("INSERT INTO cw_knowledge_chunk (id, tenant_id, kb_version_id, doc_revision_id, "
                    + "chunk_index, content, embedding, dimensions, acl_mode, created_at_ms, updated_at_ms) "
                    + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'PUBLIC', 1, 1)", rows);
                rows.clear();
            }
        }
    }

    private float[] vector() {
        float[] vector = new float[DIMENSIONS];
        for (int i = 0; i < DIMENSIONS; i++) {
            vector[i] = (float) random.nextGaussian();
        }
        return vector;
    }

    private static HikariDataSource dataSource(String database) {
        HikariDataSource source = new HikariDataSource();
        source.setJdbcUrl("jdbc:mysql://127.0.0.1:3306/" + database
            + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=Asia/Shanghai&rewriteBatchedStatements=true");
        source.setUsername("root");
        source.setPassword("root");
        source.setMaximumPoolSize(2);
        return source;
    }

    private static boolean reachable() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", 3306), 1_500);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
