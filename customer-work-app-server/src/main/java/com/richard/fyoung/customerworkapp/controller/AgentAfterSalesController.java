package com.richard.fyoung.customerworkapp.controller;

import com.richard.fyoung.customerwork.capability.aftersales.AfterSalesDeskService;
import com.richard.fyoung.customerwork.capability.aftersales.AfterSalesDeskService.PendingSummary;
import com.richard.fyoung.customerwork.capability.aftersales.AfterSalesStatuses;
import com.richard.fyoung.customerwork.capability.approval.ExecutionStatus;
import com.richard.fyoung.customerwork.capability.approval.ApprovalRequest;
import com.richard.fyoung.customerwork.capability.approval.ApprovalStatus;
import com.richard.fyoung.customerwork.capability.approval.PendingApprovalService;
import com.richard.fyoung.customerwork.capability.approval.WriteBackStatus;
import com.richard.fyoung.customerwork.core.common.PageResult;
import com.richard.fyoung.customerwork.observability.AuditSink;
import com.richard.fyoung.customerwork.safety.security.AgentAccessCredential.AgentIdentity;
import com.richard.fyoung.customerwork.safety.security.AgentAuthWebFilter;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import com.richard.fyoung.customerwork.tool.backend.entity.InvoiceRequestDO;
import com.richard.fyoung.customerwork.tool.backend.entity.RefundDO;
import com.richard.fyoung.customerwork.tool.backend.entity.RefundDeskRow;
import com.richard.fyoung.customerworkapp.web.HttpErrors;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 坐席售后处理端点（{@code /api/customer/agent/after-sales}，X-Agent-Token 鉴权）。
 *
 * <p>操作人一律取自令牌里的坐席身份，不接受请求参数。单据不存在返回 404，已被他人处理或状态不允许返回 409，
 * 售后数据源未启用返回 503；每次处理都写审计。</p>
 * @author owlzhangfq@gmail.com
 */
@RestController
@RequestMapping("/api/customer/agent/after-sales")
@Tag(name = "坐席售后处理", description = "退款审批 / 退换货 / 发票申请的查询与处理")
public class AgentAfterSalesController {

    private static final Logger log = LoggerFactory.getLogger(AgentAfterSalesController.class);
    private static final String ERROR_REQUEST = "AGENT-AFTERSALES-REQUEST-FAIL";
    private static final String AUDIT_TYPE = "after-sales-decision";
    /** 审批列表的附加筛选值：款项已付出、售后工单尚未同步。 */
    private static final String WRITE_BACK_PENDING = "WRITE_BACK_PENDING";
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_NOTE_LENGTH = 500;
    private static final int MAX_INVOICE_NO_LENGTH = 64;
    private static final Set<String> REQUEST_TYPES = Set.of(
        AfterSalesStatuses.TYPE_REFUND, AfterSalesStatuses.TYPE_RETURN, AfterSalesStatuses.TYPE_EXCHANGE);
    private static final Set<String> REQUEST_STATUSES = Set.of(AfterSalesStatuses.PENDING,
        AfterSalesStatuses.APPROVED, AfterSalesStatuses.DENIED, AfterSalesStatuses.COMPLETED);
    private static final Set<String> INVOICE_STATUSES = Set.of(AfterSalesStatuses.PENDING,
        AfterSalesStatuses.INVOICE_ISSUED, AfterSalesStatuses.INVOICE_REJECTED);

    private final PendingApprovalService approvalService;
    private final AfterSalesDeskService deskService;
    private final AuditSink auditSink;

    public AgentAfterSalesController(PendingApprovalService approvalService, AfterSalesDeskService deskService,
                                     AuditSink auditSink) {
        this.approvalService = approvalService;
        this.deskService = deskService;
        this.auditSink = auditSink;
    }

    /** 处理说明；拒绝 / 驳回时必填。 */
    public record HandleRequest(String note) {
    }

    /** 发票开具登记。 */
    public record IssueInvoiceRequest(String invoiceNo, String note) {
    }

    /** 退款审批单。 */
    public record ApprovalVO(String id, String refundNo, String sessionId, String orderId, String amount,
                             String reason, ApprovalStatus status, String operator, String decisionNote,
                             long createdAtMs, long decidedAtMs, ExecutionStatus executionStatus,
                             String executionFailureReason, int executionAttempts, WriteBackStatus writeBackStatus) {

        static ApprovalVO of(ApprovalRequest r) {
            return new ApprovalVO(r.getId(), r.getRefundNo(), r.getSessionId(), r.getOrderId(), r.getAmount(),
                r.getReason(), r.getStatus(), r.getOperator(), r.getDecisionNote(), r.getCreatedAtMs(),
                r.getDecidedAtMs(), r.getExecutionStatus(), r.getExecutionFailureReason(), r.getExecutionAttempts(), r.getWriteBackStatus());
        }
    }

    /** 售后工单；approvalId 非空时须走审批。 */
    public record AfterSalesRequestVO(String refundNo, String orderId, String type, String status, String amount,
                                      String reason, String newSpec, String operator, String handleNote,
                                      long createdAtMs, long handledAtMs, String approvalId) {

        static AfterSalesRequestVO of(RefundDO r) {
            BigDecimal amount = r.getAmount();
            return new AfterSalesRequestVO(r.getRefundNo(), r.getOrderId(), r.getType(), r.getStatus(),
                amount == null ? null : amount.toPlainString(), r.getReason(), r.getNewSpec(), r.getOperator(),
                r.getHandleNote(), r.getCreatedAtMs(), r.getHandledAtMs(),
                r instanceof RefundDeskRow row ? row.getApprovalId() : null);
        }
    }

    /** 发票申请。 */
    public record InvoiceVO(Long id, String orderId, String invoiceTitle, String status, String invoiceNo,
                            String operator, String handleNote, long createdAtMs, long handledAtMs) {

        static InvoiceVO of(InvoiceRequestDO r) {
            return new InvoiceVO(r.getId(), r.getOrderId(), r.getInvoiceTitle(), r.getStatus(), r.getInvoiceNo(),
                r.getOperator(), r.getHandleNote(), r.getCreatedAtMs(), r.getHandledAtMs());
        }
    }

    @Operation(summary = "待办数量")
    @GetMapping("/summary")
    public Mono<PendingSummary> summary(ServerWebExchange exchange) {
        return desk(exchange, agent -> deskService.summary());
    }

    @Operation(summary = "退款审批分页",
        description = "status 除审批状态外，还可传 WRITE_BACK_PENDING 查询款项已付出、售后工单尚未同步的单据")
    @GetMapping("/approvals")
    public Mono<PageResult<ApprovalVO>> approvals(@RequestParam(required = false) String status,
                                                  @RequestParam(required = false) String orderId,
                                                  @RequestParam(defaultValue = "1") int page,
                                                  @RequestParam(defaultValue = "20") int size,
                                                  ServerWebExchange exchange) {
        if (WRITE_BACK_PENDING.equals(status)) {
            return blocking(exchange, agent -> map(approvalService.pageWriteBackPending(
                trimToNull(orderId), pageNum(page), pageSize(size)), ApprovalVO::of));
        }
        return blocking(exchange, agent -> map(approvalService.page(
            parseApprovalStatus(status), trimToNull(orderId), pageNum(page), pageSize(size)), ApprovalVO::of));
    }

    @Operation(summary = "通过退款审批", description = "已接入支付执行器时随即执行退款")
    @PostMapping("/approvals/{id}/approve")
    public Mono<ApprovalVO> approve(@PathVariable String id, @RequestBody(required = false) HandleRequest request,
                                    ServerWebExchange exchange) {
        String note = note(request);
        return blocking(exchange, agent -> audited(agent, "approval-approve", id, note,
            ApprovalVO.of(approvalService.approve(id, agent, note))));
    }

    @Operation(summary = "拒绝退款审批", description = "note 必填")
    @PostMapping("/approvals/{id}/deny")
    public Mono<ApprovalVO> deny(@PathVariable String id, @RequestBody(required = false) HandleRequest request,
                                 ServerWebExchange exchange) {
        String note = requiredNote(request);
        return blocking(exchange, agent -> audited(agent, "approval-deny", id, note,
            ApprovalVO.of(approvalService.deny(id, agent, note))));
    }

    @Operation(summary = "登记退款已付出", description = "未接入支付执行器或自动执行失败，由财务线下付款后登记")
    @PostMapping("/approvals/{id}/confirm-execution")
    public Mono<ApprovalVO> confirmExecution(@PathVariable String id, ServerWebExchange exchange) {
        return blocking(exchange, agent -> audited(agent, "approval-confirm-execution", id, null,
            ApprovalVO.of(approvalService.confirmExecution(id, agent))));
    }

    @Operation(summary = "重新同步售后工单",
        description = "只把已付出的结果写回售后工单，不会再次付款；工单状态与付款结果对不上时返回 409，需人工核对")
    @PostMapping("/approvals/{id}/sync")
    public Mono<ApprovalVO> syncWriteBack(@PathVariable String id, ServerWebExchange exchange) {
        return blocking(exchange, agent -> audited(agent, "approval-sync", id, null,
            ApprovalVO.of(approvalService.syncWriteBack(id))));
    }

    @Operation(summary = "售后申请分页", description = "退款 / 退货 / 换货")
    @GetMapping("/requests")
    public Mono<PageResult<AfterSalesRequestVO>> requests(@RequestParam(required = false) String type,
                                                          @RequestParam(required = false) String status,
                                                          @RequestParam(required = false) String orderId,
                                                          @RequestParam(defaultValue = "1") int page,
                                                          @RequestParam(defaultValue = "20") int size,
                                                          ServerWebExchange exchange) {
        String requestType = oneOf(type, REQUEST_TYPES, "type");
        String requestStatus = oneOf(status, REQUEST_STATUSES, "status");
        return desk(exchange, agent -> map(deskService.requests(
            requestType, requestStatus, trimToNull(orderId), pageNum(page), pageSize(size)), AfterSalesRequestVO::of));
    }

    @Operation(summary = "通过售后申请", description = "带审批单的退款返回 409，须在退款审批中处理")
    @PostMapping("/requests/{refundNo}/approve")
    public Mono<AfterSalesRequestVO> approveRequest(@PathVariable String refundNo,
                                                    @RequestBody(required = false) HandleRequest request,
                                                    ServerWebExchange exchange) {
        String note = note(request);
        return desk(exchange, agent -> audited(agent, "request-approve", refundNo, note,
            AfterSalesRequestVO.of(deskService.approve(refundNo, agent, note))));
    }

    @Operation(summary = "拒绝售后申请", description = "note 必填")
    @PostMapping("/requests/{refundNo}/deny")
    public Mono<AfterSalesRequestVO> denyRequest(@PathVariable String refundNo,
                                                 @RequestBody(required = false) HandleRequest request,
                                                 ServerWebExchange exchange) {
        String note = requiredNote(request);
        return desk(exchange, agent -> audited(agent, "request-deny", refundNo, note,
            AfterSalesRequestVO.of(deskService.deny(refundNo, agent, note))));
    }

    @Operation(summary = "登记售后申请已完成", description = "退款已付出 / 退货已验收 / 换货已发出")
    @PostMapping("/requests/{refundNo}/complete")
    public Mono<AfterSalesRequestVO> completeRequest(@PathVariable String refundNo,
                                                     @RequestBody(required = false) HandleRequest request,
                                                     ServerWebExchange exchange) {
        String note = note(request);
        return desk(exchange, agent -> audited(agent, "request-complete", refundNo, note,
            AfterSalesRequestVO.of(deskService.complete(refundNo, agent, note))));
    }

    @Operation(summary = "发票申请分页")
    @GetMapping("/invoices")
    public Mono<PageResult<InvoiceVO>> invoices(@RequestParam(required = false) String status,
                                                @RequestParam(required = false) String orderId,
                                                @RequestParam(defaultValue = "1") int page,
                                                @RequestParam(defaultValue = "20") int size,
                                                ServerWebExchange exchange) {
        String invoiceStatus = oneOf(status, INVOICE_STATUSES, "status");
        return desk(exchange, agent -> map(deskService.invoices(
            invoiceStatus, trimToNull(orderId), pageNum(page), pageSize(size)), InvoiceVO::of));
    }

    @Operation(summary = "登记发票已开具", description = "invoiceNo 必填")
    @PostMapping("/invoices/{id}/issue")
    public Mono<InvoiceVO> issueInvoice(@PathVariable long id, @RequestBody(required = false) IssueInvoiceRequest request,
                                        ServerWebExchange exchange) {
        String invoiceNo = request == null ? null : trimToNull(request.invoiceNo());
        if (invoiceNo == null || invoiceNo.length() > MAX_INVOICE_NO_LENGTH) {
            throw badRequest("invoiceNo required, at most " + MAX_INVOICE_NO_LENGTH + " characters");
        }
        String note = checkedNote(request.note());
        return desk(exchange, agent -> audited(agent, "invoice-issue", String.valueOf(id), note,
            InvoiceVO.of(deskService.issueInvoice(id, invoiceNo, agent, note))));
    }

    @Operation(summary = "驳回发票申请", description = "note 必填")
    @PostMapping("/invoices/{id}/reject")
    public Mono<InvoiceVO> rejectInvoice(@PathVariable long id, @RequestBody(required = false) HandleRequest request,
                                         ServerWebExchange exchange) {
        String note = requiredNote(request);
        return desk(exchange, agent -> audited(agent, "invoice-reject", String.valueOf(id), note,
            InvoiceVO.of(deskService.rejectInvoice(id, agent, note))));
    }

    // ---- 内部 ----

    private <T> T audited(String agentId, String action, String referenceNo, String note, T result) {
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("action", action);
        fields.put("referenceNo", referenceNo);
        fields.put("operator", agentId);
        if (note != null) {
            fields.put("note", note);
        }
        auditSink.record(AUDIT_TYPE, fields);
        return result;
    }

    /** 依赖售后数据源的操作：未启用时语义化 503。 */
    private <T> Mono<T> desk(ServerWebExchange exchange, Function<String, T> action) {
        return blocking(exchange, agent -> {
            if (!deskService.isEnabled()) {
                throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "售后数据源未启用");
            }
            return action.apply(agent);
        });
    }

    /** 坐席与租户都取自服务端签名的令牌，阻塞 IO 切到弹性线程。 */
    private <T> Mono<T> blocking(ServerWebExchange exchange, Function<String, T> action) {
        AgentIdentity identity = exchange.getAttribute(AgentAuthWebFilter.AGENT_IDENTITY_ATTR);
        if (identity == null || !StringUtils.hasText(identity.tenantId())) {
            return Mono.error(new ResponseStatusException(HttpStatus.UNAUTHORIZED, "agent token tenant is missing"));
        }
        return Mono.fromSupplier(() -> TenantContext.callWith(identity.tenantId(),
                () -> action.apply(identity.agentId())))
            .subscribeOn(Schedulers.boundedElastic())
            .onErrorMap(DataAccessException.class, e -> {
                log.error("agent after-sales request failed, errorCode={}", ERROR_REQUEST, e);
                return new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "售后系统暂时不可用");
            })
            .onErrorMap(HttpErrors::translate);
    }

    private static <S, T> PageResult<T> map(PageResult<S> source, Function<? super S, T> mapper) {
        return new PageResult<>(source.total(), source.items().stream().map(mapper).toList());
    }

    private static ApprovalStatus parseApprovalStatus(String status) {
        if (!StringUtils.hasText(status)) {
            return null;
        }
        try {
            return ApprovalStatus.valueOf(status.trim());
        } catch (IllegalArgumentException e) {
            throw badRequest("invalid status: " + status);
        }
    }

    private static String oneOf(String value, Set<String> allowed, String field) {
        String trimmed = trimToNull(value);
        if (trimmed != null && !allowed.contains(trimmed)) {
            throw badRequest("invalid " + field + ": " + value);
        }
        return trimmed;
    }

    private static String note(HandleRequest request) {
        return request == null ? null : checkedNote(request.note());
    }

    private static String requiredNote(HandleRequest request) {
        String note = note(request);
        if (note == null) {
            throw badRequest("note required");
        }
        return note;
    }

    private static String checkedNote(String value) {
        String note = trimToNull(value);
        if (note != null && note.length() > MAX_NOTE_LENGTH) {
            throw badRequest("note must be at most " + MAX_NOTE_LENGTH + " characters");
        }
        return note;
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private static int pageNum(int page) {
        return Math.max(1, page);
    }

    private static int pageSize(int size) {
        return Math.min(MAX_PAGE_SIZE, Math.max(1, size));
    }

    private static ResponseStatusException badRequest(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
