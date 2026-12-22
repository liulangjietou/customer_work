package com.richard.fyoung.customerwork.data.ticket;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.richard.fyoung.customerwork.core.runtime.SchedulerLease;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 工单 SLA 巡检器单测：WAITING_AGENT/PROCESSING 超阈值仅告警（日志留证 + 不流转），
 * WAITING_CONFIRM/RESOLVED 超阈值真实自动流转并落事件；总开关关闭时全部停用。
 * @author owlzhangfq@gmail.com
 */
class TicketSlaSchedulerTest {

    private static final long OLD_MS_AGO = 5000;
    private static final String BREACH_CODE = "TICKET-SLA-BREACH";

    private CustomerWorkProperties propsOnlyWaiting() {
        CustomerWorkProperties p = zeroed();
        p.getTicket().setSlaWaitingSeconds(1);
        return p;
    }

    private CustomerWorkProperties zeroed() {
        CustomerWorkProperties p = new CustomerWorkProperties();
        p.getTicket().setSlaWaitingSeconds(0);
        p.getTicket().setSlaProcessingSeconds(0);
        p.getTicket().setAutoConfirmSeconds(0);
        p.getTicket().setAutoCloseSeconds(0);
        p.getTicket().setIdleCloseSeconds(0);
        return p;
    }

    private TicketService serviceWith(InMemoryTicketStore store) {
        return new TicketService(store, TicketTestSupport.providerOf());
    }

    private long past() {
        return System.currentTimeMillis() - OLD_MS_AGO;
    }

    private ListAppender<ILoggingEvent> attachAppender() {
        Logger logger = (Logger) LoggerFactory.getLogger(TicketSlaScheduler.class);
        ListAppender<ILoggingEvent> appender = new ListAppender<>();
        appender.start();
        logger.addAppender(appender);
        return appender;
    }

    private long breachCount(ListAppender<ILoggingEvent> appender) {
        return appender.list.stream()
            .filter(e -> e.getLevel() == Level.ERROR)
            .filter(e -> e.getFormattedMessage().contains(BREACH_CODE))
            .count();
    }

    @Test
    void waitingAgentOverThreshold_shouldAlertOnlyNoFlow() {
        InMemoryTicketStore store = new InMemoryTicketStore();
        store.save(Ticket.reconstruct("TK-1", "s", "u", "t", TicketCategory.OTHER, TicketPriority.NORMAL,
            TicketStatus.WAITING_AGENT, null, "reason", null, 0,
            past(), past(), past(), 0, 0, 0, past()));

        ListAppender<ILoggingEvent> appender = attachAppender();
        new TicketSlaScheduler(propsOnlyWaiting(), serviceWith(store)).runSlaCheck();

        assertTrue(breachCount(appender) >= 1, "WAITING_AGENT 超阈值应告警");
        assertEquals(TicketStatus.WAITING_AGENT, store.find("TK-1").orElseThrow().getStatus(),
            "仅告警不流转");
    }

    @Test
    void processingOverThreshold_shouldAlertOnlyNoFlow() {
        CustomerWorkProperties props = zeroed();
        props.getTicket().setSlaProcessingSeconds(1);

        InMemoryTicketStore store = new InMemoryTicketStore();
        store.save(Ticket.reconstruct("TK-2", "s", "u", "t", TicketCategory.OTHER, TicketPriority.NORMAL,
            TicketStatus.PROCESSING, "agent-1", "reason", null, 0,
            past(), past(), past(), past(), 0, 0, past()));

        ListAppender<ILoggingEvent> appender = attachAppender();
        new TicketSlaScheduler(props, serviceWith(store)).runSlaCheck();

        assertTrue(breachCount(appender) >= 1, "PROCESSING 超阈值应告警");
        assertEquals(TicketStatus.PROCESSING, store.find("TK-2").orElseThrow().getStatus(), "仅告警不流转");
    }

    @Test
    void waitingConfirmOverThreshold_shouldAutoConfirmWithEvent() {
        CustomerWorkProperties props = zeroed();
        props.getTicket().setAutoConfirmSeconds(1);

        InMemoryTicketStore store = new InMemoryTicketStore();
        store.save(Ticket.reconstruct("TK-3", "s", "u", "t", TicketCategory.OTHER, TicketPriority.NORMAL,
            TicketStatus.WAITING_CONFIRM, "agent-1", "reason", "done", 0,
            past(), past(), past(), past(), 0, 0, past()));

        TicketService svc = serviceWith(store);
        new TicketSlaScheduler(props, svc).runSlaCheck();

        assertEquals(TicketStatus.RESOLVED, store.find("TK-3").orElseThrow().getStatus(), "应自动确认");
        assertTrue(svc.findEvents("TK-3").stream()
                .anyMatch(e -> e.eventType() == TicketEventType.CONFIRM
                    && e.actorType() == TicketActorType.SYSTEM),
            "自动确认应有 SYSTEM 发起的 CONFIRM 事件");
    }

    @Test
    void resolvedOverThreshold_shouldAutoCloseWithEvent() {
        CustomerWorkProperties props = zeroed();
        props.getTicket().setAutoCloseSeconds(1);

        InMemoryTicketStore store = new InMemoryTicketStore();
        store.save(Ticket.reconstruct("TK-4", "s", "u", "t", TicketCategory.OTHER, TicketPriority.NORMAL,
            TicketStatus.RESOLVED, "agent-1", "reason", "done", 0,
            past(), past(), 0, past(), past(), 0, past()));

        TicketService svc = serviceWith(store);
        new TicketSlaScheduler(props, svc).runSlaCheck();

        assertEquals(TicketStatus.CLOSED, store.find("TK-4").orElseThrow().getStatus(), "应自动关闭");
        assertTrue(svc.findEvents("TK-4").stream()
                .anyMatch(e -> e.eventType() == TicketEventType.CLOSE
                    && e.actorType() == TicketActorType.SYSTEM),
            "自动关闭应有 SYSTEM 发起的 CLOSE 事件");
    }

    @Test
    void idleSelfService_shouldCloseWithEvent() {
        InMemoryTicketStore store = new InMemoryTicketStore();
        store.save(ticket("TK-idle", TicketStatus.AI_SERVING, past()));
        store.save(ticket("TK-fresh", TicketStatus.AI_SERVING, System.currentTimeMillis()));

        TicketService svc = serviceWith(store);
        new TicketSlaScheduler(propsOnlyIdle(), svc).runSlaCheck();

        assertEquals(TicketStatus.CLOSED, store.find("TK-idle").orElseThrow().getStatus(), "空闲超时应结束会话");
        assertTrue(svc.findEvents("TK-idle").stream()
                .anyMatch(e -> e.eventType() == TicketEventType.FORCE_CLOSE
                    && e.actorType() == TicketActorType.SYSTEM),
            "空闲结束应有 SYSTEM 发起的 FORCE_CLOSE 事件");
        assertEquals(TicketStatus.AI_SERVING, store.find("TK-fresh").orElseThrow().getStatus(),
            "刚活跃的会话不应被关闭");
    }

    /** 转人工之后用户是在等人，静默再久也不能替他关单。 */
    @ParameterizedTest
    @EnumSource(value = TicketStatus.class, names = {"WAITING_AGENT", "PROCESSING", "ON_HOLD", "WAITING_CONFIRM"})
    void idleInHumanFlow_shouldNotClose(TicketStatus status) {
        InMemoryTicketStore store = new InMemoryTicketStore();
        store.save(ticket("TK-human", status, past()));

        new TicketSlaScheduler(propsOnlyIdle(), serviceWith(store)).runSlaCheck();

        assertEquals(status, store.find("TK-human").orElseThrow().getStatus());
    }

    /** 扫描之后、关单之前用户转了人工或又发了消息，不能再按旧快照关单。 */
    @Test
    void closeAbandoned_shouldRecheckCurrentState() {
        InMemoryTicketStore store = new InMemoryTicketStore();
        store.save(ticket("TK-handoff", TicketStatus.WAITING_AGENT, past()));
        store.save(ticket("TK-back", TicketStatus.AI_SERVING, System.currentTimeMillis()));
        TicketService svc = serviceWith(store);
        long threshold = System.currentTimeMillis() - 1000;

        assertFalse(svc.closeAbandonedSelfService("TK-handoff", threshold, "idle", "test"));
        assertFalse(svc.closeAbandonedSelfService("TK-back", threshold, "idle", "test"));
        assertTrue(svc.findEvents("TK-handoff").isEmpty());
    }

    /** 告警规则与看板按这个名字和标签取数；两个阶段启动即登记为 0，否则首次超时算不出增量。 */
    @Test
    void breach_shouldCountByStage() {
        CustomerWorkProperties props = zeroed();
        props.getTicket().setSlaWaitingSeconds(1);
        props.getTicket().setSlaProcessingSeconds(1);
        InMemoryTicketStore store = new InMemoryTicketStore();
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        TicketSlaScheduler scheduler = new TicketSlaScheduler(props, serviceWith(store), null, registry);
        assertEquals(0, breaches(registry, "pending"));
        assertEquals(0, breaches(registry, "claimed"));

        store.save(ticket("TK-p1", TicketStatus.WAITING_AGENT, past()));
        store.save(ticket("TK-p2", TicketStatus.WAITING_AGENT, past()));
        store.save(ticket("TK-c1", TicketStatus.PROCESSING, past()));
        scheduler.runSlaCheck();

        assertEquals(2, breaches(registry, "pending"));
        assertEquals(1, breaches(registry, "claimed"));
    }

    private double breaches(SimpleMeterRegistry registry, String stage) {
        return registry.get("customerwork.handoff.sla.breach").tag("stage", stage).counter().count();
    }

    /** 巡检线程没有租户上下文，必须逐个租户恢复后再查询。 */
    @Test
    void scheduledRound_shouldRunWithinEachStoredTenant() {
        List<String> seen = new ArrayList<>();
        InMemoryTicketStore store = new InMemoryTicketStore() {
            @Override
            public List<String> activeTenants() {
                return List.of("tenant-a", "tenant-b");
            }

            @Override
            public List<Ticket> findByStatus(TicketStatus status) {
                seen.add(TenantContext.get());
                return super.findByStatus(status);
            }
        };

        new TicketSlaScheduler(propsOnlyWaiting(), serviceWith(store)).checkSla();

        assertEquals(List.of("tenant-a", "tenant-b"), seen);
        assertFalse(TenantContext.isPresent());
    }

    /** 装配必须把互斥锁与指标注册表交给巡检器：漏传都不报错，只是多副本重复告警、看板没有数据。 */
    @Test
    void config_shouldWireLeaseAndMeterRegistry() {
        SchedulerLease lease = mock(SchedulerLease.class);
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        beans.addBean("lease", lease);
        beans.addBean("registry", registry);

        new TicketConfig().ticketSlaScheduler(zeroed(), serviceWith(new InMemoryTicketStore()),
            beans.getBeanProvider(SchedulerLease.class), beans.getBeanProvider(MeterRegistry.class)).checkSla();

        verify(lease).runExclusively(eq("ticket-sla"), any());
        assertEquals(0, breaches(registry, "pending"));
    }

    private CustomerWorkProperties propsOnlyIdle() {
        CustomerWorkProperties props = zeroed();
        props.getTicket().setIdleCloseSeconds(1);
        return props;
    }

    private Ticket ticket(String id, TicketStatus status, long lastActiveMs) {
        return Ticket.reconstruct(id, "s-" + id, "u-" + id, "t", TicketCategory.OTHER, TicketPriority.NORMAL,
            status, null, "reason", null, 0, past(), past(), past(), past(), 0, 0, lastActiveMs);
    }

    @Test
    void idleDisabled_shouldNotForceClose() {
        CustomerWorkProperties props = zeroed();
        props.getTicket().setIdleCloseSeconds(0);

        InMemoryTicketStore store = new InMemoryTicketStore();
        store.save(Ticket.reconstruct("TK-idle0", "s", "u", "t", TicketCategory.OTHER, TicketPriority.NORMAL,
            TicketStatus.AI_SERVING, null, "reason", null, 0,
            past(), past(), past(), 0, 0, 0, past()));

        new TicketSlaScheduler(props, serviceWith(store)).runSlaCheck();

        assertEquals(TicketStatus.AI_SERVING, store.find("TK-idle0").orElseThrow().getStatus(),
            "idle-close-seconds=0 时应禁用空闲巡检");
    }

    @Test
    void idleFallback_shouldUseUpdatedAtWhenLastActiveMissing() {
        CustomerWorkProperties props = zeroed();
        props.getTicket().setIdleCloseSeconds(1);

        InMemoryTicketStore store = new InMemoryTicketStore();
        // 历史数据：lastUserActiveAtMs=0（未刷新），updatedAtMs=past()（5s 前）→ 兜底用 updatedAtMs 判定为空闲
        store.save(Ticket.reconstruct("TK-legacy", "s", "u", "t", TicketCategory.OTHER, TicketPriority.NORMAL,
            TicketStatus.AI_SERVING, null, "reason", null, 0,
            past(), past(), past(), past(), 0, 0, 0));

        new TicketSlaScheduler(props, serviceWith(store)).runSlaCheck();

        assertEquals(TicketStatus.CLOSED, store.find("TK-legacy").orElseThrow().getStatus(),
            "lastUserActiveAtMs 缺失时应用 updatedAtMs 兜底判定空闲");
    }

    @Test
    void slaDisabled_shouldDoNothing() {
        CustomerWorkProperties props = new CustomerWorkProperties();
        props.getTicket().setSlaEnabled(false);
        props.getTicket().setAutoConfirmSeconds(1);

        InMemoryTicketStore store = new InMemoryTicketStore();
        store.save(Ticket.reconstruct("TK-5", "s", "u", "t", TicketCategory.OTHER, TicketPriority.NORMAL,
            TicketStatus.WAITING_CONFIRM, "agent-1", "reason", "done", 0,
            past(), past(), past(), past(), 0, 0, past()));

        new TicketSlaScheduler(props, serviceWith(store)).runSlaCheck();

        assertEquals(TicketStatus.WAITING_CONFIRM, store.find("TK-5").orElseThrow().getStatus(),
            "总开关关闭时不应有任何流转");
    }
}
