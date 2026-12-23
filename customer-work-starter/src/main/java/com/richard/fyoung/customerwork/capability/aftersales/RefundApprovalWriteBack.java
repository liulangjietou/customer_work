package com.richard.fyoung.customerwork.capability.aftersales;

import com.richard.fyoung.customerwork.capability.approval.ApprovalDecisionListener;
import com.richard.fyoung.customerwork.capability.approval.ApprovalRequest;
import com.richard.fyoung.customerwork.capability.approval.PendingApprovalService;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import com.richard.fyoung.customerwork.tool.backend.entity.RefundDO;
import com.richard.fyoung.customerwork.tool.backend.mapper.RefundMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 把退款审批的结论写回售后工单，使客户查询进度时看到的状态与坐席的处理结果一致。
 *
 * <p>没有关联工单（表单直接收集的诉求、存量数据）或未启用售后数据源时不做任何事。</p>
 * @author owlzhangfq@gmail.com
 */
@Component
public class RefundApprovalWriteBack implements ApprovalDecisionListener {

    private static final Logger log = LoggerFactory.getLogger(RefundApprovalWriteBack.class);
    private static final String CODE_MISSING = "AFTERSALES-WRITEBACK-ORDER-MISSING";
    private static final String NOTE_AUTO_PAID = "退款执行成功";
    private static final String NOTE_MANUAL_PAID = "人工登记款项已付出";

    private final ObjectProvider<RefundMapper> refundMapper;

    public RefundApprovalWriteBack(ObjectProvider<RefundMapper> refundMapper) {
        this.refundMapper = refundMapper;
    }

    @Override
    public void onDecided(ApprovalRequest request) {
        RefundMapper mapper = refundMapper.getIfAvailable();
        if (mapper == null || request.getRefundNo() == null) {
            return;
        }
        String target = request.getStatus().name();
        if (transition(mapper, request, AfterSalesStatuses.PENDING, target,
            request.getOperator(), request.getDecisionNote())) {
            return;
        }
        RefundDO current = mapper.selectById(request.getRefundNo());
        if (current == null) {
            // 工单已被清理时仍允许把审批单处理掉，否则它会永远停在待审批。
            log.error("approval write back skipped, refund order missing, errorCode={}, approvalId={}, refundNo={}",
                CODE_MISSING, request.getId(), request.getRefundNo());
            return;
        }
        if (!target.equals(current.getStatus())) {
            throw new IllegalStateException("refund order already handled: refundNo=" + request.getRefundNo()
                + ", status=" + current.getStatus());
        }
    }

    @Override
    public void onExecuted(ApprovalRequest request, String operator) {
        RefundMapper mapper = refundMapper.getIfAvailable();
        if (mapper == null || request.getRefundNo() == null) {
            return;
        }
        String note = PendingApprovalService.SYSTEM_OPERATOR.equals(operator) ? NOTE_AUTO_PAID : NOTE_MANUAL_PAID;
        if (transition(mapper, request, AfterSalesStatuses.APPROVED, AfterSalesStatuses.COMPLETED, operator, note)) {
            return;
        }
        RefundDO current = mapper.selectById(request.getRefundNo());
        if (current == null) {
            // 工单已被清理，没有可同步的对象；继续保持待同步只会一直告警。
            log.error("refund order completion skipped, refund order missing, errorCode={}, approvalId={}, refundNo={}",
                CODE_MISSING, request.getId(), request.getRefundNo());
            return;
        }
        if (!AfterSalesStatuses.COMPLETED.equals(current.getStatus())) {
            throw new IllegalStateException("refund order status does not match the executed payout: refundNo="
                + request.getRefundNo() + ", status=" + current.getStatus());
        }
    }

    private static boolean transition(RefundMapper mapper, ApprovalRequest request, String from, String to,
                                      String operator, String note) {
        return mapper.transition(TenantContext.require(), request.getRefundNo(), from, to, operator,
            AfterSalesDeskService.limitNote(note), System.currentTimeMillis()) == 1;
    }
}
