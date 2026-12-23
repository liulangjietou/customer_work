package com.richard.fyoung.customerwork.data.ticket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customerwork.core.support.MybatisTestSupport;
import com.richard.fyoung.customerwork.data.outbox.MybatisOutboxStore;
import com.richard.fyoung.customerwork.data.outbox.OutboxHandler;
import com.richard.fyoung.customerwork.data.outbox.OutboxMessage;
import com.richard.fyoung.customerwork.data.outbox.OutboxService;
import com.richard.fyoung.customerwork.data.outbox.mapper.OutboxMessageMapper;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkPersistenceConfig;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkSchemaMigrator;
import com.richard.fyoung.customerwork.infra.config.properties.OutboxProperties;
import com.richard.fyoung.customerwork.infra.transaction.CustomerWorkTransactionExecutor;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import com.zaxxer.hikari.HikariDataSource;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.Test;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/** 门控测试：工单、审计事件和 Outbox 必须同成同败。 */
class TicketOutboxTransactionIntegrationTest {

    private static final String HOST = "localhost";
    private static final int PORT = 3306;
    private static final String USERNAME = "root";
    private static final String PASSWORD = "root";

    @Test
    void create_shouldAtomicallyCommitOrRollbackTicketEventAndOutbox() throws Exception {
        assumeTrue(reachable(), "MySQL 不可达，跳过工单 Outbox 事务门控测试");
        String database = "cw_outbox_tx_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        assumeTrue(createDatabase(database), "MySQL 测试账号无建库权限，跳过");

        try (HikariDataSource dataSource = dataSource(database)) {
            migrate(dataSource, database);
            SqlSessionTemplate template = MybatisTestSupport.template(dataSource);
            MybatisTicketStore ticketStore = new MybatisTicketStore(
                template.getMapper(com.richard.fyoung.customerwork.data.ticket.mapper.TicketMapper.class),
                template.getMapper(com.richard.fyoung.customerwork.data.ticket.mapper.TicketEventMapper.class));
            OutboxService outboxService = new OutboxService(
                new MybatisOutboxStore(template.getMapper(OutboxMessageMapper.class)),
                new OutboxProperties(), List.of());
            OutboxTicketEventPublisher delegate = new OutboxTicketEventPublisher(outboxService, new ObjectMapper());
            DataSourceTransactionManager transactionManager = new DataSourceTransactionManager(dataSource);
            TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
            CustomerWorkTransactionExecutor executor = action ->
                transactionTemplate.execute(status -> action.get());

            TicketEventPublisher failingPublisher = (ticket, event) -> {
                delegate.publish(ticket, event);
                throw new IllegalStateException("simulated publish failure");
            };
            TicketService failingService = new TicketService(ticketStore, failingPublisher, executor);
            assertThrows(IllegalStateException.class, () -> failingService.createForSession(
                "S-ROLLBACK", "U-1", "rollback", TicketCategory.ORDER));
            assertEquals(0, count(dataSource, "cw_ticket"));
            assertEquals(0, count(dataSource, "cw_ticket_event"));
            assertEquals(0, count(dataSource, "cw_outbox_message"));

            TicketService service = new TicketService(ticketStore, delegate, executor);
            service.createForSession("S-COMMIT", "U-1", "commit", TicketCategory.ORDER);
            assertEquals(1, count(dataSource, "cw_ticket"));
            assertEquals(1, count(dataSource, "cw_ticket_event"));
            assertEquals(1, count(dataSource, "cw_outbox_message"));
        } finally {
            dropDatabase(database);
        }
    }

    @Test
    void outboxShouldDispatchAcrossTenantsWithProductionTenantInterceptor() throws Exception {
        assumeTrue(reachable(), "MySQL 不可达，跳过 Outbox 多租户门控测试");
        String database = "cw_outbox_tenant_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        assumeTrue(createDatabase(database), "MySQL 测试账号无建库权限，跳过");

        try (HikariDataSource dataSource = dataSource(database)) {
            CustomerWorkProperties customerWorkProperties = new CustomerWorkProperties();
            customerWorkProperties.getSession().getMysql().setDatabase(database);
            customerWorkProperties.getSession().getMysql().setMigrationEnabled(true);
            customerWorkProperties.getTenant().setEnabled(true);
            new CustomerWorkSchemaMigrator(dataSource, customerWorkProperties).afterPropertiesSet();

            SqlSessionFactory factory = new CustomerWorkPersistenceConfig()
                .customerWorkSqlSessionFactory(dataSource, customerWorkProperties);
            SqlSessionTemplate template = new SqlSessionTemplate(factory);
            MybatisOutboxStore store = new MybatisOutboxStore(template.getMapper(OutboxMessageMapper.class));
            AtomicReference<String> handledTenant = new AtomicReference<>();
            OutboxHandler handler = new OutboxHandler() {
                @Override
                public String type() {
                    return "tenant-probe";
                }

                @Override
                public void handle(OutboxMessage message) {
                    handledTenant.set(TenantContext.require());
                }
            };
            OutboxService service = new OutboxService(store, new OutboxProperties(), List.of(handler));

            TenantContext.runWith("tenant-a", () -> service.publish("tenant-probe", "TK-1", "{}"));
            assertEquals("tenant-a", scalar(dataSource,
                "SELECT tenant_id FROM cw_outbox_message WHERE aggregate_id = 'TK-1'"));
            assertEquals(1, service.dispatchDue());
            assertEquals("tenant-a", handledTenant.get());
            assertNull(TenantContext.get());
        } finally {
            dropDatabase(database);
        }
    }

    /**
     * 两个副本各用自己的连接同时为同一用户新建会话。A 建完但还没提交时 B 才开始：
     * 没有用户行锁的话，B 看不到 A 未提交的工单，会再建一张。
     */
    @Test
    void sameUserOpeningFromTwoConnections_shouldYieldOneTicket() throws Exception {
        assumeTrue(reachable(), "MySQL 不可达，跳过会话唯一性门控测试");
        String database = "cw_session_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        assumeTrue(createDatabase(database), "MySQL 测试账号无建库权限，跳过");

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try (HikariDataSource first = dataSource(database); HikariDataSource second = dataSource(database)) {
            CustomerWorkProperties properties = new CustomerWorkProperties();
            properties.getSession().getMysql().setDatabase(database);
            properties.getSession().getMysql().setMigrationEnabled(true);
            properties.getTenant().setEnabled(true);
            new CustomerWorkSchemaMigrator(first, properties).afterPropertiesSet();
            try (Connection connection = first.getConnection(); Statement statement = connection.createStatement()) {
                statement.executeUpdate("INSERT INTO cw_user (tenant_id, id, username, password_hash, created_at_ms) "
                    + "VALUES ('tenant-a', 'U-1', 'u1', 'x', 1)");
            }
            CountDownLatch created = new CountDownLatch(1);
            CountDownLatch commit = new CountDownLatch(1);
            TicketService serviceA = tenantService(first, properties, (ticket, event) -> {
                created.countDown();
                await(commit);
            });
            TicketService serviceB = tenantService(second, properties, (ticket, event) -> { });

            Future<SessionOpening> a = pool.submit(() -> TenantContext.callWith("tenant-a",
                () -> serviceA.openForUser("uU-1:conv-a", "U-1", TicketCategory.CONSULT)));
            await(created);
            Future<SessionOpening> b = pool.submit(() -> TenantContext.callWith("tenant-a",
                () -> serviceB.openForUser("uU-1:conv-b", "U-1", TicketCategory.CONSULT)));
            assertThrows(TimeoutException.class, () -> b.get(500, TimeUnit.MILLISECONDS), "A 提交前 B 必须等待");
            commit.countDown();

            SessionOpening opened = a.get(10, TimeUnit.SECONDS);
            SessionOpening refused = b.get(10, TimeUnit.SECONDS);
            assertFalse(opened.occupied());
            assertTrue(refused.occupied());
            assertEquals(opened.ticket().getId(), refused.ticket().getId());
            assertEquals(1, count(first, "cw_ticket"));
        } finally {
            pool.shutdownNow();
            dropDatabase(database);
        }
    }

    private TicketService tenantService(HikariDataSource dataSource, CustomerWorkProperties properties,
                                        TicketEventPublisher publisher) throws Exception {
        SqlSessionTemplate template = new SqlSessionTemplate(
            new CustomerWorkPersistenceConfig().customerWorkSqlSessionFactory(dataSource, properties));
        // 没有 XML 的 Mapper 线上由扫描注册，这里补上
        template.getConfiguration().addMapper(
            com.richard.fyoung.customerwork.data.ticket.mapper.TicketEventMapper.class);
        TransactionTemplate transaction = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        return new TicketService(new MybatisTicketStore(
            template.getMapper(com.richard.fyoung.customerwork.data.ticket.mapper.TicketMapper.class),
            template.getMapper(com.richard.fyoung.customerwork.data.ticket.mapper.TicketEventMapper.class)),
            publisher, action -> transaction.execute(status -> action.get()));
    }

    private static void await(CountDownLatch latch) {
        try {
            assertTrue(latch.await(10, TimeUnit.SECONDS));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    private void migrate(HikariDataSource dataSource, String database) {
        CustomerWorkProperties properties = new CustomerWorkProperties();
        properties.getSession().getMysql().setDatabase(database);
        properties.getSession().getMysql().setMigrationEnabled(true);
        new CustomerWorkSchemaMigrator(dataSource, properties).afterPropertiesSet();
    }

    private int count(HikariDataSource dataSource, String table) throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery("SELECT COUNT(*) FROM `" + table + "`")) {
            resultSet.next();
            return resultSet.getInt(1);
        }
    }

    private String scalar(HikariDataSource dataSource, String sql) throws Exception {
        try (Connection connection = dataSource.getConnection();
             Statement statement = connection.createStatement();
             ResultSet resultSet = statement.executeQuery(sql)) {
            resultSet.next();
            return resultSet.getString(1);
        }
    }

    private boolean createDatabase(String database) {
        try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("CREATE DATABASE `" + database
                + "` DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private void dropDatabase(String database) {
        try (Connection connection = adminConnection(); Statement statement = connection.createStatement()) {
            statement.executeUpdate("DROP DATABASE IF EXISTS `" + database + "`");
        } catch (Exception ignored) {
            // 随机测试库清理失败不覆盖原始断言，可按 cw_outbox_tx_* 识别。
        }
    }

    private Connection adminConnection() throws Exception {
        return DriverManager.getConnection("jdbc:mysql://" + HOST + ":" + PORT
            + "/?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC", USERNAME, PASSWORD);
    }

    private HikariDataSource dataSource(String database) {
        HikariDataSource dataSource = new HikariDataSource();
        dataSource.setJdbcUrl("jdbc:mysql://" + HOST + ":" + PORT + "/" + database
            + "?useSSL=false&allowPublicKeyRetrieval=true&serverTimezone=UTC");
        dataSource.setUsername(USERNAME);
        dataSource.setPassword(PASSWORD);
        dataSource.setMaximumPoolSize(3);
        dataSource.setPoolName("ticket-outbox-tx-test");
        return dataSource;
    }

    private boolean reachable() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(HOST, PORT), 1500);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
}
