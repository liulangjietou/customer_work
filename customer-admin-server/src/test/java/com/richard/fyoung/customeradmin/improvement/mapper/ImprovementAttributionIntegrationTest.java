package com.richard.fyoung.customeradmin.improvement.mapper;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.spring.MybatisSqlSessionFactoryBean;
import com.richard.fyoung.customerwork.capability.knowledgegap.KnowledgeGap;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkSchemaMigrator;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** 用真实 MySQL 核对归因口径：只有新版本、窗口内、同一问题的真实对话才算数。 */
class ImprovementAttributionIntegrationTest {

    private static final String TENANT = "tenant-a";
    private static final String NEW_REVISION = "rev-new";
    private static final String QUESTION = "退款多久到账";
    private static final String HASH = KnowledgeGap.hashOf(QUESTION);
    private static final long START = 1_000L;
    private static final long END = 2_000L;

    private final String database = "improvement_attr_" + UUID.randomUUID().toString().replace("-", "");
    private JdbcTemplate server;
    private JdbcTemplate jdbc;
    private ImprovementSignalMapper mapper;

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(reachable(), "MySQL 不可达，跳过归因口径集成测试");
        server = new JdbcTemplate(dataSource(""));
        server.execute("CREATE DATABASE " + database + " CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
        DriverManagerDataSource source = dataSource(database);
        new CustomerWorkSchemaMigrator(source).afterPropertiesSet();
        jdbc = new JdbcTemplate(source);
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.setMapUnderscoreToCamelCase(true);
        configuration.addMapper(ImprovementSignalMapper.class);
        MybatisSqlSessionFactoryBean factory = new MybatisSqlSessionFactoryBean();
        factory.setDataSource(source);
        factory.setConfiguration(configuration);
        mapper = new SqlSessionTemplate(factory.getObject()).getMapper(ImprovementSignalMapper.class);
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.execute("DROP DATABASE IF EXISTS " + database);
        }
    }

    @Test
    void badcaseExposure_shouldCountOnlyTargetQuestionOnNewRevisionInsideWindow() {
        call(TENANT, "s1", NEW_REVISION, "CHAT", " " + QUESTION + " ", 1_100L);
        call(TENANT, "s2", NEW_REVISION, "CHAT", "怎么开发票", 1_100L);
        call(TENANT, "s3", NEW_REVISION, "EVALUATION", QUESTION, 1_100L);
        call(TENANT, "s4", "rev-old", "CHAT", QUESTION, 1_100L);
        call(TENANT, "s5", NEW_REVISION, "CHAT", QUESTION, END);
        call("Tenant-A", "s6", NEW_REVISION, "CHAT", QUESTION, 1_100L);

        assertEquals(1L, mapper.badcaseExposures(TENANT, HASH, NEW_REVISION, START, END));
    }

    @Test
    void badcaseRecurrence_shouldFollowFeedbackBackToTheAnswerItIsAbout() {
        // 窗口内对旧版本回答的反馈：不算新版本复发
        call(TENANT, "s1", "rev-old", "CHAT", QUESTION, 900L);
        message("s1", "A-old", 950L);
        call(TENANT, "s1", NEW_REVISION, "CHAT", QUESTION, 1_100L);
        message("s1", "A-new", 1_150L);
        badcase("b-old", "s1", "A-old", 1_200L);
        assertEquals(0L, recurrences());

        // 对新版本回答的反馈，点踩与质检命中同一次回答只算一次
        badcase("b-new", "s1", "A-new", 1_300L);
        badcase("b-quality", "s1", null, 1_310L);
        assertEquals(1L, recurrences());

        // 窗口结束后才登记的反馈不改变结论，扫描再晚也一样
        call(TENANT, "s2", NEW_REVISION, "CHAT", QUESTION, 1_900L);
        message("s2", "A-late", 1_950L);
        badcase("b-late", "s2", "A-late", END);
        assertEquals(1L, recurrences());
    }

    @Test
    void knowledgeRetrieval_shouldUseReplayEvidence() {
        retrieval("s1", HASH, "HIT");
        retrieval("s2", HASH, "MISS");
        retrieval("s3", HASH, "ERROR");
        retrieval("s4", KnowledgeGap.hashOf("别的问题"), "MISS");
        call(TENANT, "s5", NEW_REVISION, "CHAT", QUESTION, 1_100L);

        assertEquals(2L, retrievals(List.of("HIT", "MISS")));
        assertEquals(1L, retrievals(List.of("MISS")));
    }

    private long recurrences() {
        return mapper.badcaseRecurrences(TENANT, HASH, NEW_REVISION, START, END);
    }

    private long retrievals(List<String> statuses) {
        return mapper.knowledgeRetrievals(TENANT, HASH, NEW_REVISION, START, END, statuses);
    }

    private void call(String tenant, String session, String revision, String type, String question, long startMs) {
        jdbc.update("INSERT INTO cw_agent_call_log(tenant_id,session_id,runtime_revision,session_type,question,"
            + "start_time,end_time) VALUES(?,?,?,?,?,?,?)", tenant, session, revision, type, question, startMs, startMs);
    }

    private void retrieval(String session, String queryHash, String status) {
        call(TENANT, session, NEW_REVISION, "CHAT", QUESTION, 1_100L);
        jdbc.update("UPDATE cw_agent_call_log SET replay_snapshot_json = ? WHERE session_id = ?",
            "{\"ragRetrievals\":[{\"querySha256\":\"" + queryHash + "\",\"status\":\"" + status + "\"}]}", session);
    }

    private void message(String session, String messageId, long createdAtMs) {
        jdbc.update("INSERT INTO cw_chat_message(tenant_id,message_id,session_id,sender_type,content,created_at_ms)"
            + " VALUES(?,?,?,'BOT','答复',?)", TENANT, messageId, session, createdAtMs);
    }

    private void badcase(String id, String session, String messageId, long createdAtMs) {
        jdbc.update("INSERT INTO cw_badcase(tenant_id,id,source,session_id,message_id,user_input,signal_hash,created_at_ms)"
            + " VALUES(?,?,'NEGATIVE_FEEDBACK',?,?,?,?,?)", TENANT, id, session, messageId, QUESTION, HASH, createdAtMs);
    }

    private static DriverManagerDataSource dataSource(String database) {
        return new DriverManagerDataSource("jdbc:mysql://127.0.0.1:3306/" + database
            + "?useUnicode=true&characterEncoding=utf8&useSSL=false&serverTimezone=Asia/Shanghai"
            + "&allowPublicKeyRetrieval=true", "root", "root");
    }

    private static boolean reachable() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress("127.0.0.1", 3306), 500);
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }
}
