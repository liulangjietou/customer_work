package com.richard.fyoung.customerwork.core.memory;

import static org.junit.jupiter.api.Assertions.assertNull;
import com.richard.fyoung.customerwork.core.memory.entity.HarnessMemoryDO;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.richard.fyoung.customerwork.core.memory.mapper.HarnessMemoryMapper;
import com.richard.fyoung.customerwork.core.support.MybatisTestSupport;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * MyBatis-Plus Harness 分层记忆存储测试（对接本机 MySQL：localhost:3306，root/root，
 * 库 agent_scope_customer_work，表 cw_harness_memory 由 {@link MybatisTestSupport#ensureSchema} 建好）。
 *
 * <p>MySQL 不可达时自动跳过（assumeTrue）。重点验证 upsert 语义（同一 workspace 恒定一行）
 * 与长路径 scopeId——后者正是 {@code scope_hash} 存在的理由。</p>
 * @author owlzhangfq@gmail.com
 */
class MybatisHarnessMemoryStoreTest {

    private static final String HOST = "localhost";
    private static final int PORT = 3306;

    private HikariDataSource dataSource;
    private MybatisHarnessMemoryStore store;
    private HarnessMemoryMapper mapper;
    private String scopeId;

    @BeforeEach
    void setUp() {
        assumeTrue(reachable(HOST, PORT), "MySQL 不可达（" + HOST + ":" + PORT + "），跳过该测试");

        dataSource = MybatisTestSupport.mysqlDataSource("test-harness-memory-pool");
        MybatisTestSupport.ensureSchema(dataSource);
        mapper = MybatisTestSupport.mapper(dataSource, HarnessMemoryMapper.class);
        store = new MybatisHarnessMemoryStore(mapper);
        scopeId = "/tmp/workspace-" + UUID.randomUUID();
    }

    @AfterEach
    void tearDown() {
        if (store != null && scopeId != null) {
            mapper.delete(new QueryWrapper<HarnessMemoryDO>().eq("scope_id", scopeId));
        }
        if (dataSource != null) {
            dataSource.close();
        }
    }

    @Test
    void load_shouldReturnNone_whenNeverSaved() {
        assertEquals(HarnessMemorySnapshot.NONE, store.load(scopeId));
    }

    @Test
    void save_shouldOnlySucceedOnTheVersionThatWasRead() {
        long first = store.save(scopeId, 0, "{\"MEMORY.md\":\"偏好顺丰\"}", null).orElseThrow();
        assertTrue(store.save(scopeId, 0, "{}", null).isEmpty(), "另一个副本同时首次写入，不能覆盖");

        long second = store.save(scopeId, first, "{\"a\":\"第二版\"}", "[]").orElseThrow();
        assertTrue(store.save(scopeId, first, "{\"a\":\"基于旧版\"}", null).isEmpty());

        assertTrue(second > first);
        assertEquals(new HarnessMemorySnapshot(second, 0, "{\"a\":\"第二版\"}", "[]"), store.load(scopeId));
    }

    @Test
    void erase_shouldLeaveEmptyRecordThatRejectsOlderWriters() {
        long before = store.save(scopeId, 0, "{\"a\":\"住址\"}", "[]").orElseThrow();

        store.erase(scopeId);

        HarnessMemorySnapshot erased = store.load(scopeId);
        assertTrue(erased.version() > before);
        assertEquals(erased.version(), erased.erasedVersion());
        assertEquals("{}", erased.content());
        assertNull(erased.conflicts());
        assertTrue(store.save(scopeId, before, "{\"a\":\"住址\"}", null).isEmpty(), "旧副本不能把已清除的内容写回");

        long after = store.save(scopeId, erased.version(), "{\"a\":\"新记忆\"}", null).orElseThrow();
        assertEquals(erased.version(), store.load(scopeId).erasedVersion(), "清除点要保留，继续拦住更早的副本");
        store.erase(scopeId);
        assertTrue(store.load(scopeId).erasedVersion() > after);
    }

    @Test
    void erase_shouldCreateRecord_whenNeverSaved() {
        store.erase(scopeId);

        HarnessMemorySnapshot erased = store.load(scopeId);
        assertTrue(erased.exists());
        assertEquals(erased.version(), erased.erasedVersion());
    }

    @Test
    void saveThenLoad_shouldWorkWithLongScope() {
        // 长标识是 scope_hash 存在的理由：直接给 512 字节的 VARCHAR 建唯一索引会撞 InnoDB 索引长度上限
        scopeId = "/very/deep/nested/path/" + "segment/".repeat(50) + UUID.randomUUID();

        store.save(scopeId, 0, "{}", null);

        assertEquals("{}", store.load(scopeId).content());
    }

    private static boolean reachable(String host, int port) {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 1500);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
