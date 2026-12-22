package com.richard.fyoung.customerwork.data.ticket;

import com.richard.fyoung.customerwork.core.runtime.SchedulerLease;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

import java.util.List;

/**
 * 工单巡检：对超期工单告警或自动流转。
 *
 * <ul>
 *   <li>{@code AI_SERVING}：用户静默超过 {@code idle-close-seconds} 视为已离开，结束会话；</li>
 *   <li>{@code WAITING_AGENT} 超 {@code sla-waiting-seconds} 未接单、{@code PROCESSING} 超
 *       {@code sla-processing-seconds} 未处理完：只告警，不替坐席流转，更不关单。用户此时在等人工，
 *       不说话不代表离开，关掉就等于把求助的人丢下；</li>
 *   <li>{@code WAITING_CONFIRM} 超 {@code auto-confirm-seconds} 未确认：视为认可，自动确认；</li>
 *   <li>{@code RESOLVED} 超 {@code auto-close-seconds}：关闭归档；</li>
 *   <li>{@code ON_HOLD}：坐席主动挂起，不处理。</li>
 * </ul>
 *
 * <p>整体受 {@code customer-work.ticket.sla-enabled} 控制，各阈值 &lt;=0 时单独禁用对应检查。
 * 单张工单流转失败只记录日志，不影响其余工单。</p>
 * @author owlzhangfq@gmail.com
 */
public class TicketSlaScheduler {

    private static final Logger log = LoggerFactory.getLogger(TicketSlaScheduler.class);

    /** 多副本互斥；单副本部署下等价于直接执行。 */
    private final SchedulerLease schedulerLease;

    private static final String SLA_BREACH_CODE = "TICKET-SLA-BREACH";
    private static final String SLA_AUTO_FLOW_FAIL = "TICKET-SLA-AUTOFLOW-FAIL";
    private static final String SYSTEM_ACTOR = "sla-scheduler";
    private static final String AUTO_CONFIRM_NOTE = "SLA auto-confirm: no user objection in time window";
    private static final String AUTO_CLOSE_NOTE = "SLA auto-close: resolved and aged out";
    private static final String IDLE_CLOSE_NOTE = "idle timeout auto close: no user activity in time window";
    private static final int MILLIS_PER_SECOND = 1000;

    /** 告警规则与看板按这个名字和标签取值查询，改名要一并改 docker/observability。 */
    private static final String METRIC_SLA_BREACH = "customerwork.handoff.sla.breach";
    private static final String TAG_STAGE = "stage";
    private static final String STAGE_PENDING = "pending";
    private static final String STAGE_CLAIMED = "claimed";

    private final CustomerWorkProperties properties;
    private final TicketService ticketService;
    private final MeterRegistry meterRegistry;

    /** 兼容既有显式构造（单副本 / 离线单测）：不加多副本互斥。 */
    public TicketSlaScheduler(CustomerWorkProperties properties, TicketService ticketService) {
        this(properties, ticketService, null, null);
    }

    public TicketSlaScheduler(CustomerWorkProperties properties, TicketService ticketService,
                              SchedulerLease schedulerLease, MeterRegistry meterRegistry) {
        this.properties = properties;
        this.ticketService = ticketService;
        this.schedulerLease = schedulerLease == null ? SchedulerLease.noLease() : schedulerLease;
        this.meterRegistry = meterRegistry == null ? new SimpleMeterRegistry() : meterRegistry;
        // 启动即以 0 登记：告警用 increase() 计算，序列首次出现时直接是 1 会漏掉第一次超时
        breachCounter(STAGE_PENDING);
        breachCounter(STAGE_CLAIMED);
    }

    @Scheduled(fixedDelayString = "${customer-work.runtime.scheduler-fixed-delay-ms:60000}")
    public void checkSla() {
        // 工单 SLA：多副本会把同一条超时告警重复发出去，淹没真正需要处理的那条
        schedulerLease.runExclusively("ticket-sla", this::runSlaCheck);
    }

    /** 一轮巡检，不经过多副本互斥。巡检没有请求身份，逐个恢复租户上下文，否则多租户下查询会被拦截器拒绝。 */
    public void runSlaCheck() {
        if (TenantContext.isPresent()) {
            doCheckSla();
            return;
        }
        for (String tenantId : ticketService.activeTenants()) {
            TenantContext.runWith(tenantId, this::doCheckSla);
        }
    }

    private void doCheckSla() {
        if (!properties.getTicket().isSlaEnabled()) {
            return;
        }
        checkWaitingAgentSla();
        checkProcessingSla();
        autoConfirmStale();
        autoCloseStale();
        idleCloseStale();
    }

    /** WAITING_AGENT 超阈值未接单：仅告警（无自动兜底）。 */
    void checkWaitingAgentSla() {
        long slaSeconds = properties.getTicket().getSlaWaitingSeconds();
        if (slaSeconds <= 0) {
            return;
        }
        long threshold = System.currentTimeMillis() - slaSeconds * MILLIS_PER_SECOND;
        for (Ticket ticket : store(TicketStatus.WAITING_AGENT)) {
            if (ticket.getHandoffAtMs() > 0 && ticket.getHandoffAtMs() < threshold) {
                breach(ticket, STAGE_PENDING, ticket.getHandoffAtMs(), slaSeconds);
            }
        }
    }

    /** PROCESSING 超阈值未处理完：仅告警（无自动兜底）。 */
    void checkProcessingSla() {
        long slaSeconds = properties.getTicket().getSlaProcessingSeconds();
        if (slaSeconds <= 0) {
            return;
        }
        long threshold = System.currentTimeMillis() - slaSeconds * MILLIS_PER_SECOND;
        for (Ticket ticket : store(TicketStatus.PROCESSING)) {
            if (ticket.getClaimedAtMs() > 0 && ticket.getClaimedAtMs() < threshold) {
                breach(ticket, STAGE_CLAIMED, ticket.getClaimedAtMs(), slaSeconds);
            }
        }
    }

    /** WAITING_CONFIRM 超阈值用户未确认：自动确认（合理兜底）。 */
    void autoConfirmStale() {
        long slaSeconds = properties.getTicket().getAutoConfirmSeconds();
        if (slaSeconds <= 0) {
            return;
        }
        long threshold = System.currentTimeMillis() - slaSeconds * MILLIS_PER_SECOND;
        for (Ticket ticket : store(TicketStatus.WAITING_CONFIRM)) {
            if (ticket.getUpdatedAtMs() < threshold) {
                autoFlow(() -> ticketService.confirm(ticket.getId(), TicketActorType.SYSTEM, SYSTEM_ACTOR),
                    ticket.getId(), "auto-confirm");
            }
        }
    }

    /** RESOLVED 超阈值：自动关闭归档。 */
    void autoCloseStale() {
        long slaSeconds = properties.getTicket().getAutoCloseSeconds();
        if (slaSeconds <= 0) {
            return;
        }
        long threshold = System.currentTimeMillis() - slaSeconds * MILLIS_PER_SECOND;
        for (Ticket ticket : store(TicketStatus.RESOLVED)) {
            if (ticket.getResolvedAtMs() > 0 && ticket.getResolvedAtMs() < threshold) {
                autoFlow(() -> ticketService.close(ticket.getId(), AUTO_CLOSE_NOTE,
                    TicketActorType.SYSTEM, SYSTEM_ACTOR), ticket.getId(), "auto-close");
            }
        }
    }

    /** AI 自助会话中用户已离开：结束会话。 */
    void idleCloseStale() {
        long idleSeconds = properties.getTicket().getIdleCloseSeconds();
        if (idleSeconds <= 0) {
            return;
        }
        long threshold = System.currentTimeMillis() - idleSeconds * MILLIS_PER_SECOND;
        for (Ticket ticket : store(TicketStatus.AI_SERVING)) {
            if (ticket.isAbandonedSelfService(threshold)) {
                autoFlow(() -> ticketService.closeAbandonedSelfService(ticket.getId(), threshold,
                    IDLE_CLOSE_NOTE, SYSTEM_ACTOR), ticket.getId(), "idle-close");
            }
        }
    }

    private List<Ticket> store(TicketStatus status) {
        return ticketService.findByStatus(status);
    }

    private void breach(Ticket ticket, String stage, long sinceMs, long slaSeconds) {
        breachCounter(stage).increment();
        long ageSeconds = (System.currentTimeMillis() - sinceMs) / MILLIS_PER_SECOND;
        log.error("ticket SLA breach, code={}, stage={}, id={}, ageSeconds={}, slaSeconds={}",
            SLA_BREACH_CODE, stage, ticket.getId(), ageSeconds, slaSeconds);
    }

    private Counter breachCounter(String stage) {
        return Counter.builder(METRIC_SLA_BREACH).tag(TAG_STAGE, stage).register(meterRegistry);
    }

    /** 单张自动流转容错：异常只 error 日志、不中断其余工单。 */
    private void autoFlow(Runnable action, String ticketId, String kind) {
        try {
            action.run();
            log.info("ticket SLA {} processed: id={}", kind, ticketId);
        } catch (Exception e) {
            log.error("ticket SLA auto-flow failed, code={}, kind={}, id={}",
                SLA_AUTO_FLOW_FAIL, kind, ticketId, e);
        }
    }
}
