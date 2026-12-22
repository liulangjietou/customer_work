package com.richard.fyoung.customerwork.capability.approval;

/**
 * 审批结果监听扩展点：把审批结论带回发起审批的业务单据（如售后工单）。
 *
 * <p>审批单与业务单是两张表，只推进审批单会让客户查询进度时一直看到"待人工复核"。</p>
 * @author owlzhangfq@gmail.com
 */
public interface ApprovalDecisionListener {

    /**
     * 人工决策已写入审批单。与决策处于<b>同一事务</b>：抛异常会连同决策一起回滚，
     * 操作员看到失败后可以重新审批，不会出现两边结论不一致。
     */
    void onDecided(ApprovalRequest request);

    /**
     * 资金动作已经执行（真实执行器成功，或人工登记线下打款）。
     *
     * <p>在执行结果落定之后调用，异常只记日志：钱已经动了，不能因为回写失败把执行状态改回去再付一次。</p>
     *
     * @param operator 登记人；由执行器自动完成时为 {@link PendingApprovalService#SYSTEM_OPERATOR}
     */
    void onExecuted(ApprovalRequest request, String operator);
}
