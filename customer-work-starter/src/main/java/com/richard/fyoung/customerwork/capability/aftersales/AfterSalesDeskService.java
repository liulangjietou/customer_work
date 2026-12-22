package com.richard.fyoung.customerwork.capability.aftersales;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.richard.fyoung.customerwork.capability.approval.ApprovalRequest;
import com.richard.fyoung.customerwork.capability.approval.ApprovalStatus;
import com.richard.fyoung.customerwork.capability.approval.PendingApprovalService;
import com.richard.fyoung.customerwork.core.common.PageResult;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import com.richard.fyoung.customerwork.tool.backend.entity.InvoiceRequestDO;
import com.richard.fyoung.customerwork.tool.backend.entity.RefundDO;
import com.richard.fyoung.customerwork.tool.backend.entity.RefundDeskRow;
import com.richard.fyoung.customerwork.tool.backend.mapper.InvoiceRequestMapper;
import com.richard.fyoung.customerwork.tool.backend.mapper.RefundMapper;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import java.util.NoSuchElementException;

/**
 * 坐席售后处理台：处理智能体登记下来的退货、换货与发票申请，以及没有审批单的退款。
 *
 * <p>带审批单的退款只能在审批流程里处理：审批单掌握打款执行状态，绕开它直接改工单会让两边结论不一致。
 * 所有状态推进都是带期望状态的条件更新，两名坐席同时操作时后一位得到冲突。</p>
 *
 * <p>售后数据源未启用（{@code tool-backend.mode!=jdbc}）时 {@link #isEnabled()} 为 false，由接入层返回 503。</p>
 * @author owlzhangfq@gmail.com
 */
@Service
public class AfterSalesDeskService {

    /** 与 {@code handle_note} 列宽一致。 */
    private static final int MAX_NOTE_LENGTH = 500;

    private final RefundMapper refundMapper;
    private final InvoiceRequestMapper invoiceRequestMapper;
    private final PendingApprovalService approvalService;

    public AfterSalesDeskService(ObjectProvider<RefundMapper> refundMapper,
                                 ObjectProvider<InvoiceRequestMapper> invoiceRequestMapper,
                                 PendingApprovalService approvalService) {
        this.refundMapper = refundMapper.getIfAvailable();
        this.invoiceRequestMapper = invoiceRequestMapper.getIfAvailable();
        this.approvalService = approvalService;
    }

    /** 各类待办数量，供处理台角标使用。 */
    public record PendingSummary(long approvals, long requests, long invoices) {
    }

    /** 售后数据源是否已启用。 */
    public boolean isEnabled() {
        return refundMapper != null && invoiceRequestMapper != null;
    }

    /** 当前租户的待办数量；带审批单的退款只计入审批，不重复计数。 */
    public PendingSummary summary() {
        long approvals = approvalService.page(ApprovalStatus.PENDING, null, 1, 1).total();
        long requests = refundMapper.countDirectPending(TenantContext.require());
        long invoices = invoiceRequestMapper.selectCount(new QueryWrapper<InvoiceRequestDO>()
            .eq("tenant_id", TenantContext.require()).eq("status", AfterSalesStatuses.PENDING));
        return new PendingSummary(approvals, requests, invoices);
    }

    /** 售后工单分页（条件均可为 null）。 */
    public PageResult<RefundDeskRow> requests(String type, String status, String orderId, int page, int size) {
        IPage<RefundDeskRow> rows = refundMapper.pageForDesk(
            Page.of(page, size), TenantContext.require(), type, status, orderId);
        return new PageResult<>(rows.getTotal(), rows.getRecords());
    }

    /** 发票申请分页（条件均可为 null）。 */
    public PageResult<InvoiceRequestDO> invoices(String status, String orderId, int page, int size) {
        IPage<InvoiceRequestDO> rows = invoiceRequestMapper.selectPage(Page.of(page, size),
            new QueryWrapper<InvoiceRequestDO>()
                .eq("tenant_id", TenantContext.require())
                .eq(status != null, "status", status)
                .eq(orderId != null, "order_id", orderId)
                .orderByDesc("created_at_ms", "id"));
        return new PageResult<>(rows.getTotal(), rows.getRecords());
    }

    /** 通过售后申请。 */
    public RefundDO approve(String refundNo, String operator, String note) {
        return handle(refundNo, AfterSalesStatuses.PENDING, AfterSalesStatuses.APPROVED, operator, note);
    }

    /** 拒绝售后申请。 */
    public RefundDO deny(String refundNo, String operator, String note) {
        return handle(refundNo, AfterSalesStatuses.PENDING, AfterSalesStatuses.DENIED, operator, note);
    }

    /** 登记已处理完成：退款已付出 / 退货已验收 / 换货已发出。 */
    public RefundDO complete(String refundNo, String operator, String note) {
        return handle(refundNo, AfterSalesStatuses.APPROVED, AfterSalesStatuses.COMPLETED, operator, note);
    }

    /** 登记发票已开具。 */
    public InvoiceRequestDO issueInvoice(long id, String invoiceNo, String operator, String note) {
        return handleInvoice(id, AfterSalesStatuses.INVOICE_ISSUED, invoiceNo, operator, note);
    }

    /** 驳回发票申请。 */
    public InvoiceRequestDO rejectInvoice(long id, String operator, String note) {
        return handleInvoice(id, AfterSalesStatuses.INVOICE_REJECTED, null, operator, note);
    }

    private RefundDO handle(String refundNo, String from, String to, String operator, String note) {
        RefundDO current = requireRefund(refundNo);
        String approvalId = approvalService.findByRefundNo(refundNo).map(ApprovalRequest::getId).orElse(null);
        if (approvalId != null) {
            throw new IllegalStateException("refund order must be handled through its approval: refundNo="
                + refundNo + ", approvalId=" + approvalId);
        }
        if (refundMapper.transition(TenantContext.require(), refundNo, from, to, operator,
            limitNote(note), System.currentTimeMillis()) != 1) {
            throw new IllegalStateException("refund order status does not allow this operation: refundNo="
                + refundNo + ", status=" + current.getStatus());
        }
        return requireRefund(refundNo);
    }

    private InvoiceRequestDO handleInvoice(long id, String status, String invoiceNo, String operator, String note) {
        InvoiceRequestDO current = requireInvoice(id);
        if (invoiceRequestMapper.complete(TenantContext.require(), id, status, invoiceNo, operator,
            limitNote(note), System.currentTimeMillis()) != 1) {
            throw new IllegalStateException("invoice request already handled: id=" + id
                + ", status=" + current.getStatus());
        }
        return requireInvoice(id);
    }

    /** 显式限定租户：未启用租户插件时也不能凭单号读到其他租户的数据。 */
    private RefundDO requireRefund(String refundNo) {
        RefundDO record = refundMapper.selectOne(new QueryWrapper<RefundDO>()
            .eq("tenant_id", TenantContext.require()).eq("refund_no", refundNo));
        if (record == null) {
            throw new NoSuchElementException("refund order not found: " + refundNo);
        }
        return record;
    }

    private InvoiceRequestDO requireInvoice(long id) {
        InvoiceRequestDO record = invoiceRequestMapper.selectOne(new QueryWrapper<InvoiceRequestDO>()
            .eq("tenant_id", TenantContext.require()).eq("id", id));
        if (record == null) {
            throw new NoSuchElementException("invoice request not found: " + id);
        }
        return record;
    }

    static String limitNote(String note) {
        return note == null || note.length() <= MAX_NOTE_LENGTH ? note : note.substring(0, MAX_NOTE_LENGTH);
    }
}
