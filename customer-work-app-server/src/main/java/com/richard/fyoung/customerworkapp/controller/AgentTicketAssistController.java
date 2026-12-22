package com.richard.fyoung.customerworkapp.controller;

import com.richard.fyoung.customerwork.capability.assist.TicketExecutionView;
import com.richard.fyoung.customerwork.data.ticket.Ticket;
import com.richard.fyoung.customerwork.infra.diagnostics.DiagnosticService;
import java.util.function.Function;
import com.richard.fyoung.customerwork.capability.assist.ConversationSummaryService;
import com.richard.fyoung.customerwork.capability.assist.TicketAssistView;
import com.richard.fyoung.customerwork.data.ticket.TicketService;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import com.richard.fyoung.customerwork.safety.tenant.TenantContextThreadLocalAccessor;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

/** 沿用坐席令牌和工单读取权限，从当前租户的真实工单推导会话，不接受浏览器指定会话。 */
@RestController
@RequestMapping("/api/customer/agent/tickets")
public class AgentTicketAssistController {
    private static final int EXECUTION_STEP_LIMIT = 50;

    private final TicketService tickets;
    private final ConversationSummaryService summaries;
    private final DiagnosticService diagnostics;

    public AgentTicketAssistController(TicketService tickets, ConversationSummaryService summaries,
                                       DiagnosticService diagnostics) {
        this.tickets = tickets;
        this.summaries = summaries;
        this.diagnostics = diagnostics;
    }

    /** 只读当前有效摘要或规则整理；读取失败保留错误语义，不额外调用模型。 */
    @GetMapping("/{id}/assist")
    public Mono<TicketAssistView> assist(@PathVariable String id) {
        return withTicket(id, ticket ->
            new TicketAssistView(ticket.getId(), summaries.readCurrent(ticket.getSessionId())));
    }

    /** 智能体在这个会话里的处理过程，用于判断它做到了哪一步。 */
    @GetMapping("/{id}/execution")
    public Mono<TicketExecutionView> execution(@PathVariable String id) {
        return withTicket(id, ticket -> TicketExecutionView.of(ticket.getId(),
            diagnostics.diagnose(ticket.getSessionId(), EXECUTION_STEP_LIMIT, 0)));
    }

    private <T> Mono<T> withTicket(String id, Function<Ticket, T> reader) {
        return Mono.deferContextual(context -> {
            String tenant = context.getOrDefault(TenantContextThreadLocalAccessor.KEY, TenantContext.get());
            return Mono.fromCallable(() -> TenantContext.callWith(tenant, () -> {
                var ticket = tickets.find(id).orElseThrow(() ->
                    new ResponseStatusException(HttpStatus.NOT_FOUND, "工单不存在或已不可访问"));
                return reader.apply(ticket);
            })).subscribeOn(Schedulers.boundedElastic());
        });
    }
}
