package com.richard.fyoung.customerwork.capability.aftersales;

import com.richard.fyoung.customerwork.capability.approval.WriteBackBacklog;
import com.richard.fyoung.customerwork.capability.approval.WriteBackStatus;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import com.richard.fyoung.customerwork.capability.aftersales.AfterSalesDeskService.PendingSummary;
import com.richard.fyoung.customerwork.capability.approval.ApprovalDecisionListener;
import com.richard.fyoung.customerwork.capability.approval.ApprovalExecutionHandler;
import com.richard.fyoung.customerwork.capability.approval.ApprovalRequest;
import com.richard.fyoung.customerwork.capability.approval.ApprovalStatus;
import com.richard.fyoung.customerwork.capability.approval.ApprovalTimeoutScheduler;
import com.richard.fyoung.customerwork.capability.approval.MybatisApprovalStore;
import com.richard.fyoung.customerwork.capability.approval.PendingApprovalService;
import com.richard.fyoung.customerwork.capability.approval.mapper.ApprovalMapper;
import com.richard.fyoung.customerwork.core.support.MybatisTestSupport;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.infra.transaction.CustomerWorkTransactionExecutor;
import com.richard.fyoung.customerwork.safety.security.AgentInvocationIdentity;
import com.richard.fyoung.customerwork.safety.security.AgentInvocationIdentityContext;
import com.richard.fyoung.customerwork.safety.subjectquota.QuotaSubjectType;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import com.richard.fyoung.customerwork.tool.AfterSalesTools;
import com.richard.fyoung.customerwork.tool.backend.MybatisAfterSalesBackend;
import com.richard.fyoung.customerwork.tool.backend.mapper.InvoiceRequestMapper;
import com.richard.fyoung.customerwork.tool.backend.mapper.OrderMapper;
import com.richard.fyoung.customerwork.tool.backend.mapper.RefundMapper;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;

import java.net.InetSocketAddress;
import java.net.Socket;
import java.sql.DriverManager;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 售后处理闭环（真实 MySQL + 正式迁移）：客户申请 → 坐席处理 → 客户查询到结果。
 * @author owlzhangfq@gmail.com
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class AfterSalesDeskIntegrationTest {

    private static final String HOST = System.getenv().getOrDefault("MYSQL_HOST", "localhost");
    private static final int PORT = Integer.parseInt(System.getenv().getOrDefault("MYSQL_PORT", "3306"));
    private static final String MYSQL_USER = System.getenv().getOrDefault("MYSQL_USERNAME", "root");
    private static final String MYSQL_PASSWORD = System.getenv().getOrDefault("MYSQL_PASSWORD", "root");
    private static final String TENANT = "tenant-desk-a";
    private static final String OTHER_TENANT = "tenant-desk-b";
    private static final String USER = "user-desk";
    private static final String ORDER = "desk-order-1";
    private static final String AGENT = "agent-7";
    private static final Duration TIMEOUT = Duration.ofSeconds(10);

    private final String database = "cw_desk_" + UUID.randomUUID().toString().replace("-", "");
    private final List<String> reminders = new CopyOnWriteArrayList<>();
    private boolean databaseCreated;
    private HikariDataSource dataSource;
    private JdbcTemplate jdbc;
    private RefundMapper refundMapper;
    private InvoiceRequestMapper invoiceMapper;
    private ApprovalMapper approvalMapper;
    private MybatisApprovalStore store;
    private CustomerWorkTransactionExecutor transactions;
    private PendingWorkPublisher publisher;
    private MybatisAfterSalesBackend backend;

    @BeforeAll
    void createIsolatedDatabase() throws Exception {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(HOST, PORT), 500);
        } catch (Exception unavailable) {
            assumeTrue(false, "MySQL 不可达，跳过售后处理闭环测试");
        }
        try (var connection = DriverManager.getConnection(url(""), MYSQL_USER, MYSQL_PASSWORD);
             var statement = connection.createStatement()) {
            statement.execute("CREATE DATABASE " + database + " CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci");
            databaseCreated = true;
        }
        dataSource = new HikariDataSource();
        dataSource.setJdbcUrl(url(database));
        dataSource.setUsername(MYSQL_USER);
        dataSource.setPassword(MYSQL_PASSWORD);
        dataSource.setMaximumPoolSize(3);
        MybatisTestSupport.ensureSchema(dataSource);
        jdbc = new JdbcTemplate(dataSource);
        var template = MybatisTestSupport.template(dataSource);
        refundMapper = template.getMapper(RefundMapper.class);
        invoiceMapper = template.getMapper(InvoiceRequestMapper.class);
        approvalMapper = template.getMapper(ApprovalMapper.class);
        store = new MybatisApprovalStore(approvalMapper);
        TransactionTemplate tx = new TransactionTemplate(new DataSourceTransactionManager(dataSource));
        transactions = action -> tx.execute(status -> action.get());
        publisher = new PendingWorkPublisher(provider(new PendingWorkListener() {
            @Override
            public void onPending(PendingWork work) {
                reminders.add("pending:" + work.kind());
            }

            @Override
            public void onOverdue(PendingWork work) {
                reminders.add("overdue:" + TenantContext.get() + ":" + work.orderId());
            }
        }));
        backend = new MybatisAfterSalesBackend(refundMapper, invoiceMapper,
            template.getMapper(OrderMapper.class), publisher, transactions);
    }

    @BeforeEach
    void seed() {
        for (String table : List.of("cw_approval", "cw_refund", "cw_invoice_request", "cw_order")) {
            jdbc.update("DELETE FROM " + table);
        }
        jdbc.update("INSERT INTO cw_order (tenant_id, order_id, user_id, product_id, product_name, amount, status, "
            + "receiver_addr, created_at_ms) VALUES (?,?,?,'P1','耳机',299.00,'已签收','地址',1)", TENANT, ORDER, USER);
        reminders.clear();
        TenantContext.clear();
        AgentInvocationIdentityContext.clear();
    }

    @AfterEach
    void clear() {
        TenantContext.clear();
        AgentInvocationIdentityContext.clear();
    }

    @AfterAll
    void removeIsolatedDatabase() throws Exception {
        if (dataSource != null) {
            dataSource.close();
        }
        if (databaseCreated) {
            try (var connection = DriverManager.getConnection(url(""), MYSQL_USER, MYSQL_PASSWORD);
                 var statement = connection.createStatement()) {
                statement.execute("DROP DATABASE " + database);
            }
        }
    }

    @Test
    void approvedRefundIsVisibleToCustomerAndCompletesAfterManualPayout() {
        PendingApprovalService approvals = approvals(writeBack());
        ApprovalRequest request = submitRefund(approvals);
        assertTrue(progress().contains("待人工复核"));

        inTenant(() -> approvals.approve(request.getId(), AGENT, "核实通过"));
        assertTrue(progress().contains("审核通过"), progress());
        assertEquals("APPROVED:" + AGENT + ":核实通过", refundState());

        // 未接入支付执行器：执行失败，由财务线下付款后登记
        inTenant(() -> approvals.confirmExecution(request.getId(), "finance-1"));
        assertTrue(progress().contains("款项已付出"), progress());
        assertThrows(IllegalStateException.class,
            () -> inTenant(() -> approvals.confirmExecution(request.getId(), "finance-1")), "同一笔不能登记两次");
        assertEquals(0, inTenant(() -> approvals.retryExecutionFailures(5)), "登记后巡检不得再次触发打款");
    }

    @Test
    void automaticPayoutCompletesRefundOrder() {
        List<String> paid = new ArrayList<>();
        PendingApprovalService approvals = approvals(writeBack(), context -> paid.add(context.request().getRefundNo()));
        ApprovalRequest request = submitRefund(approvals);
        inTenant(() -> approvals.approve(request.getId(), AGENT));
        assertEquals(List.of(request.getRefundNo()), paid);
        assertTrue(refundState().startsWith("COMPLETED:" + PendingApprovalService.SYSTEM_OPERATOR), refundState());
    }

    @Test
    void deniedRefundIsVisibleToCustomer() {
        PendingApprovalService approvals = approvals(writeBack());
        ApprovalRequest request = submitRefund(approvals);
        inTenant(() -> approvals.deny(request.getId(), AGENT, "超出期限"));
        assertTrue(progress().contains("审核未通过"), progress());
    }

    @Test
    void writeBackFailureRollsBackTheDecisionSoItCanBeRetried() {
        PendingApprovalService failing = approvals(new ApprovalDecisionListener() {
            @Override
            public void onDecided(ApprovalRequest request) {
                throw new IllegalStateException("write back failed");
            }

            @Override
            public void onExecuted(ApprovalRequest request, String operator) {
            }
        });
        ApprovalRequest request = submitRefund(failing);
        assertThrows(IllegalStateException.class, () -> inTenant(() -> failing.approve(request.getId(), AGENT)));
        assertEquals(ApprovalStatus.PENDING, inTenant(() -> store.find(request.getId())).orElseThrow().getStatus());

        inTenant(() -> approvals(writeBack()).approve(request.getId(), AGENT));
        assertTrue(refundState().startsWith("APPROVED:"), refundState());
    }

    /** 审批登记失败时退款单必须一起回滚，否则会留下一张绕过审批、可直接处理的退款单。 */
    @Test
    void approvalFailureLeavesNoRefundAndRetryCreatesExactlyOnePair() {
        AtomicBoolean failing = new AtomicBoolean(true);
        MybatisApprovalStore flaky = new MybatisApprovalStore(approvalMapper) {
            @Override
            public void save(ApprovalRequest request) {
                if (failing.get()) {
                    throw new IllegalStateException("approval store unavailable");
                }
                super.save(request);
            }
        };
        PendingApprovalService approvals = new PendingApprovalService(flaky, provider(null),
            provider(writeBack()), provider(transactions), publisher);
        AfterSalesTools tools = new AfterSalesTools(backend, approvals, "session-1");

        assertThrows(IllegalStateException.class,
            () -> asCustomer(() -> tools.submitRefund(ORDER, "299.00", "不想要了")));
        assertEquals(0, count("cw_refund"), "审批没登记成功，不能留下退款单");
        assertEquals(List.of(), reminders, "回滚的申请不能提醒坐席");

        failing.set(false);
        asCustomer(() -> tools.submitRefund(ORDER, "299.00", "不想要了"));
        assertEquals(1, count("cw_refund"));
        assertEquals(1, count("cw_approval"));
        assertEquals(List.of("pending:REFUND_APPROVAL"), reminders);
    }

    /** 提交成功但响应丢失：客户用同样内容重试，得到原来那一对单号。 */
    @Test
    void replayedRefundReturnsTheOriginalPair() {
        AfterSalesTools tools = new AfterSalesTools(backend, approvals(writeBack()), "session-1");
        String first = asCustomer(() -> tools.submitRefund(ORDER, "299.00", "不想要了"));
        String replayed = asCustomer(() -> tools.submitRefund(ORDER, "299", " 不想要了 "));

        String refundNo = jdbc.queryForObject("SELECT refund_no FROM cw_refund", String.class);
        String approvalId = jdbc.queryForObject("SELECT id FROM cw_approval", String.class);
        assertTrue(first.contains(refundNo) && first.contains(approvalId), first);
        assertTrue(replayed.contains(refundNo) && replayed.contains(approvalId), replayed);
        assertTrue(replayed.contains("没有重复创建"), replayed);
        assertEquals(1, reminders.size(), "重试不能重复提醒坐席");
    }

    @Test
    void partialRefundsAndResubmissionAfterDecisionAreSeparateApplications() {
        PendingApprovalService approvals = approvals(writeBack());
        AfterSalesTools tools = new AfterSalesTools(backend, approvals, "session-1");
        asCustomer(() -> tools.submitRefund(ORDER, "50.00", "左耳机坏了"));
        asCustomer(() -> tools.submitRefund(ORDER, "50.00", "充电盒坏了"));
        asCustomer(() -> tools.submitRefund(ORDER, "30.00", "左耳机坏了"));
        assertEquals(3, count("cw_refund"), "同一订单的多次部分退款都要受理");

        inTenant(approvals::list).forEach(request ->
            inTenant(() -> approvals.deny(request.getId(), AGENT, "请补充凭证")));
        asCustomer(() -> tools.submitRefund(ORDER, "50.00", "左耳机坏了"));
        assertEquals(4, count("cw_refund"), "已有结论后可以用同样的内容重新申请");
    }

    @Test
    void concurrentIdenticalRefundsProduceOnePair() throws Exception {
        AfterSalesTools tools = new AfterSalesTools(backend, approvals(writeBack()), "session-1");
        int parallel = 3;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService workers = Executors.newFixedThreadPool(parallel);
        try {
            List<Future<String>> replies = new ArrayList<>();
            for (int i = 0; i < parallel; i++) {
                replies.add(workers.submit(() -> {
                    start.await();
                    return asCustomer(() -> tools.submitRefund(ORDER, "299.00", "不想要了"));
                }));
            }
            start.countDown();
            String refundNo = null;
            for (Future<String> reply : replies) {
                String text = reply.get(20, TimeUnit.SECONDS);
                refundNo = jdbc.queryForObject("SELECT refund_no FROM cw_refund", String.class);
                assertTrue(text.contains(refundNo), text);
            }
        } finally {
            workers.shutdownNow();
        }
        assertEquals(1, count("cw_refund"));
        assertEquals(1, count("cw_approval"));
    }

    /** 付款成功后售后工单写回失败：重启后的巡检补上，且不会再付一次。 */
    @Test
    void failedWriteBackIsCompensatedWithoutPayingAgain() {
        List<String> paid = new ArrayList<>();
        ApprovalExecutionHandler payout = context -> paid.add(context.request().getRefundNo());
        AtomicBoolean orderStoreDown = new AtomicBoolean(true);
        RefundApprovalWriteBack writeBack = writeBack();
        ApprovalDecisionListener unstable = new ApprovalDecisionListener() {
            @Override
            public void onDecided(ApprovalRequest request) {
                writeBack.onDecided(request);
            }

            @Override
            public void onExecuted(ApprovalRequest request, String operator) {
                if (orderStoreDown.get()) {
                    throw new IllegalStateException("order store unavailable");
                }
                writeBack.onExecuted(request, operator);
            }
        };
        PendingApprovalService approvals = approvals(unstable, payout);
        ApprovalRequest request = submitRefund(approvals);
        inTenant(() -> approvals.approve(request.getId(), AGENT));
        assertTrue(progress().contains("审核通过"), "故障期间客户看到的是旧进度");
        assertEquals(1, store.writeBackBacklog().count(), "积压必须可被监控看到");
        assertEquals(request.getId(),
            inTenant(() -> approvals.pageWriteBackPending(ORDER, 1, 20)).items().get(0).getId());

        // 重启：全新的服务实例，只有数据库里的状态
        PendingApprovalService restarted = approvals(unstable, payout);
        ApprovalTimeoutScheduler scheduler = new ApprovalTimeoutScheduler(new CustomerWorkProperties(), restarted);
        scheduler.retryWriteBacks();
        assertEquals(1, store.writeBackBacklog().count(), "仍失败时继续保留");

        orderStoreDown.set(false);
        scheduler.retryWriteBacks();
        scheduler.retryExecutionFailures();
        assertTrue(progress().contains("款项已付出"), progress());
        assertEquals("COMPLETED:system:退款执行成功", refundState());
        assertEquals(WriteBackBacklog.EMPTY, store.writeBackBacklog());
        assertEquals(1, paid.size(), "补写不能触发第二次付款");
    }

    /** 工单状态与付款结果对不上时不能自动改写，留给人工核对。 */
    @Test
    void mismatchedRefundStaysInBacklogUntilResolvedManually() {
        PendingApprovalService approvals = approvals(writeBack(), context ->
            jdbc.update("UPDATE cw_refund SET status = 'DENIED'"));
        ApprovalRequest request = submitRefund(approvals);
        inTenant(() -> approvals.approve(request.getId(), AGENT));
        assertThrows(IllegalStateException.class, () -> inTenant(() -> approvals.syncWriteBack(request.getId())));
        assertEquals(0, inTenant(approvals::retryWriteBacks));

        jdbc.update("UPDATE cw_refund SET status = 'APPROVED'");
        assertEquals(WriteBackStatus.SYNCED,
            inTenant(() -> approvals.syncWriteBack(request.getId())).getWriteBackStatus());
        assertTrue(refundState().startsWith("COMPLETED:"), refundState());
    }

    @Test
    void refundWithApprovalCannotBypassApproval() {
        PendingApprovalService approvals = approvals(writeBack());
        ApprovalRequest request = submitRefund(approvals);
        AfterSalesDeskService desk = desk(approvals);
        assertThrows(IllegalStateException.class,
            () -> inTenant(() -> desk.approve(request.getRefundNo(), AGENT, null)));
        assertEquals(request.getId(),
            inTenant(() -> desk.requests("REFUND", "PENDING", ORDER, 1, 20)).items().get(0).getApprovalId());
        assertEquals(new PendingSummary(1, 0, 0), inTenant(desk::summary), "带审批单的退款只在审批里计数");
    }

    @Test
    void returnAndInvoiceAreHandledAndReportedToCustomer() {
        AfterSalesDeskService desk = desk(approvals(writeBack()));
        asCustomer(() -> backend.submitReturn(ORDER, "不合适"));
        asCustomer(() -> backend.requestInvoice(ORDER, "张三"));
        assertEquals(List.of("pending:RETURN", "pending:INVOICE"), reminders);
        assertEquals(new PendingSummary(0, 1, 1), inTenant(desk::summary));

        String refundNo = inTenant(() -> desk.requests("RETURN", null, null, 1, 20)).items().get(0).getRefundNo();
        long invoiceId = inTenant(() -> desk.invoices("PENDING", null, 1, 20)).items().get(0).getId();
        assertThrows(IllegalStateException.class, () -> inTenant(() -> desk.complete(refundNo, AGENT, null)),
            "未审核不能直接完成");
        inTenant(() -> desk.approve(refundNo, AGENT, null));
        assertThrows(IllegalStateException.class, () -> inTenant(() -> desk.deny(refundNo, AGENT, "晚了")),
            "已被处理的申请不能再次处理");
        inTenant(() -> desk.complete(refundNo, AGENT, "已验收"));
        assertEquals("INV-1", inTenant(() -> desk.issueInvoice(invoiceId, "INV-1", AGENT, null)).getInvoiceNo());
        assertThrows(IllegalStateException.class,
            () -> inTenant(() -> desk.rejectInvoice(invoiceId, AGENT, "重复")));

        String progress = progress();
        assertTrue(progress.contains("退货申请：已处理完成"), progress);
        assertTrue(progress.contains("发票申请：已开具"), progress);
        assertEquals(new PendingSummary(0, 0, 0), inTenant(desk::summary));
    }

    @Test
    void otherTenantCannotReadOrHandle() {
        AfterSalesDeskService desk = desk(approvals(writeBack()));
        asCustomer(() -> backend.submitReturn(ORDER, "不合适"));
        String refundNo = jdbc.queryForObject("SELECT refund_no FROM cw_refund", String.class);
        TenantContext.runWith(OTHER_TENANT, () -> {
            assertEquals(0, desk.requests(null, null, null, 1, 20).total());
            assertThrows(NoSuchElementException.class, () -> desk.approve(refundNo, AGENT, null));
        });
    }

    /** 本用例环境没有租户插件，隔离全靠存储层显式带条件，与未启用多租户的部署一致。 */
    @Test
    void otherTenantCannotReadOrDecideApproval() {
        PendingApprovalService approvals = approvals(writeBack());
        ApprovalRequest request = submitRefund(approvals);
        TenantContext.runWith(OTHER_TENANT, () -> {
            assertTrue(approvals.list().isEmpty());
            assertEquals(0, approvals.page(null, null, 1, 20).total());
            assertTrue(approvals.findByRefundNo(request.getRefundNo()).isEmpty());
            assertThrows(NoSuchElementException.class, () -> approvals.approve(request.getId(), AGENT));
        });
        assertEquals("PENDING", jdbc.queryForObject("SELECT status FROM cw_approval", String.class));
    }

    @Test
    void overdueApprovalRemindsOnceInItsOwnTenantWithoutCallerContext() {
        PendingApprovalService approvals = approvals(writeBack());
        submitRefund(approvals);
        jdbc.update("UPDATE cw_approval SET created_at_ms = 1");
        reminders.clear();
        CustomerWorkProperties properties = new CustomerWorkProperties();
        properties.getHumanApproval().setTimeoutSeconds(60);
        ApprovalTimeoutScheduler scheduler = new ApprovalTimeoutScheduler(properties, approvals);
        scheduler.runTimeoutCheck();
        scheduler.runTimeoutCheck();
        assertEquals(List.of("overdue:" + TENANT + ":" + ORDER), reminders);
        assertFalse(TenantContext.isPresent());
    }

    private ApprovalRequest submitRefund(PendingApprovalService approvals) {
        asCustomer(() -> new AfterSalesTools(backend, approvals, "session-1").submitRefund(ORDER, "299.00", "不想要了"));
        return inTenant(approvals::list).get(0);
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM " + table, Integer.class);
    }

    private String progress() {
        return asCustomer(() -> backend.queryRefundProgress(ORDER));
    }

    private String refundState() {
        return jdbc.queryForObject("SELECT CONCAT_WS(':', status, operator, handle_note) FROM cw_refund", String.class);
    }

    private RefundApprovalWriteBack writeBack() {
        return new RefundApprovalWriteBack(provider(refundMapper));
    }

    private AfterSalesDeskService desk(PendingApprovalService approvals) {
        return new AfterSalesDeskService(provider(refundMapper), provider(invoiceMapper), approvals);
    }

    private PendingApprovalService approvals(ApprovalDecisionListener listener, ApprovalExecutionHandler... handlers) {
        return new PendingApprovalService(store, provider(handlers.length == 0 ? null : handlers[0]),
            provider(listener), provider(transactions), publisher);
    }

    /** bean 为 null 时等价于容器里没有该类型。 */
    private static <T> ObjectProvider<T> provider(T bean) {
        return new ObjectProvider<>() {
            @Override
            public T getObject() {
                return bean;
            }

            @Override
            public T getObject(Object... args) {
                return bean;
            }

            @Override
            public T getIfUnique() {
                return bean;
            }

            @Override
            public T getIfAvailable() {
                return bean;
            }

            @Override
            public Stream<T> orderedStream() {
                return Stream.ofNullable(bean);
            }
        };
    }

    private static <T> T inTenant(Supplier<T> action) {
        return TenantContext.callWith(TENANT, action);
    }

    private static String asCustomer(Supplier<Mono<String>> action) {
        AgentInvocationIdentity identity = new AgentInvocationIdentity(TENANT, QuotaSubjectType.USER, USER, true);
        return AgentInvocationIdentityContext.callWith(identity,
            () -> TenantContext.callWith(TENANT, action)).block(TIMEOUT);
    }

    private static String url(String database) {
        return "jdbc:mysql://" + HOST + ":" + PORT + "/" + database
            + "?useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=UTF-8&serverTimezone=Asia/Shanghai"
            + "&allowMultiQueries=true";
    }
}
