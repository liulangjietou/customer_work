package com.richard.fyoung.customerwork.capability.approval;

import lombok.Getter;
import lombok.Setter;

/**
 * 人工审批单（充血：自带状态流转方法，非纯数据袋）。
 *
 * <p>标识与诉求字段不可变；状态与决策字段随人工决策流转。状态机由 {@link #approve}/{@link #deny}
 * 在 PENDING 终态校验下推进，避免重复决策。</p>
 *
 * <p><b>决策 vs 执行分层</b>：{@link #approve} 只推进"人工决策"（{@code status=APPROVED}）；
 * 决策生效（如实际打款）是否成功由 {@link #markExecuted}/{@link #markExecutionFailed} 另行推进
 * {@link #executionStatus}——避免下游回调失败被 approve 的 fast-fail 状态机悄悄吞掉。</p>
 * @author owlzhangfq@gmail.com
 */
@Getter
public class ApprovalRequest {

    private final String id;
    private final ApprovalType type;
    private final String sessionId;
    private final String orderId;
    private final String amount;
    private final String reason;
    private final long createdAtMs;
    /** 关联的售后工单号；审批不是由售后工单产生（如表单直接收集）时为 null。 */
    private final String refundNo;

    @Setter
    private volatile ApprovalStatus status = ApprovalStatus.PENDING;
    private volatile String operator;
    private volatile String decisionNote;
    private volatile long decidedAtMs;

    private volatile ExecutionStatus executionStatus = ExecutionStatus.NOT_APPLICABLE;
    private volatile String executionFailureReason;
    private volatile int executionAttempts;
    /** 款项付出的登记人；自动执行时为 {@link PendingApprovalService#SYSTEM_OPERATOR}。 */
    private volatile String executedBy;
    private volatile long executedAtMs;
    private volatile WriteBackStatus writeBackStatus = WriteBackStatus.NONE;

    public ApprovalRequest(String id, ApprovalType type, String sessionId,
                           String orderId, String amount, String reason, long createdAtMs) {
        this(id, type, sessionId, orderId, amount, reason, createdAtMs, null);
    }

    public ApprovalRequest(String id, ApprovalType type, String sessionId,
                           String orderId, String amount, String reason, long createdAtMs, String refundNo) {
        this.id = id;
        this.type = type;
        this.sessionId = sessionId;
        this.orderId = orderId;
        this.amount = amount;
        this.reason = reason;
        this.createdAtMs = createdAtMs;
        this.refundNo = refundNo;
    }

    /** 人工放行：仅 PENDING 可推进，否则 fast-fail 拒绝重复决策。 */
    public void approve(String operator, String note, long whenMs) {
        decide(ApprovalStatus.APPROVED, operator, note, whenMs);
    }

    /** 人工拒绝：仅 PENDING 可推进，否则 fast-fail 拒绝重复决策。 */
    public void deny(String operator, String note, long whenMs) {
        decide(ApprovalStatus.DENIED, operator, note, whenMs);
    }

    private void decide(ApprovalStatus target, String operator, String note, long whenMs) {
        if (status != ApprovalStatus.PENDING) {
            throw new IllegalStateException("approval already decided: id=" + id + ", status=" + status);
        }
        this.status = target;
        this.operator = operator;
        this.decisionNote = note;
        this.decidedAtMs = whenMs;
    }

    /** 取得执行租约：累计尝试次数，并把开始时间与 fencing token 写入现有原因字段。 */
    public void markExecuting(long startedAtMs, String fencingToken) {
        this.executionAttempts++;
        this.executionStatus = ExecutionStatus.EXECUTING;
        this.executionFailureReason = executionMarker(startedAtMs, fencingToken);
    }

    /** 下游执行（如实际打款）成功：清除失败原因。 */
    public void markExecuted() {
        if (this.executionStatus != ExecutionStatus.EXECUTING) {
            this.executionAttempts++;
        }
        this.executionStatus = ExecutionStatus.EXECUTED;
        this.executionFailureReason = null;
    }

    /** 登记款项已付出；有关联售后工单时同时标记为待同步，两者不可分开。 */
    void markExecuted(String operator, long whenMs) {
        markExecuted();
        this.executedBy = operator;
        this.executedAtMs = whenMs;
        this.writeBackStatus = refundNo == null ? WriteBackStatus.NONE : WriteBackStatus.PENDING;
    }

    /** 业务单据已同步。 */
    void markWriteBackSynced() {
        this.writeBackStatus = WriteBackStatus.SYNCED;
    }

    /** 下游执行失败：记录失败原因，供巡检重试与告警。 */
    public void markExecutionFailed(String reason) {
        if (this.executionStatus != ExecutionStatus.EXECUTING) {
            this.executionAttempts++;
        }
        this.executionStatus = ExecutionStatus.EXECUTE_FAILED;
        this.executionFailureReason = reason;
    }

    static String executionMarker(long startedAtMs, String fencingToken) {
        return "EXECUTING:" + startedAtMs + ":" + fencingToken;
    }

    /**
     * 供持久化存储层（如 {@link MybatisApprovalStore}）从数据源重建已有工单——跳过
     * {@link #approve}/{@link #deny} 的业务状态机校验（这不是一次新的人工决策，只是把已发生过的
     * 决策结果读回内存）。包级可见，仅供本包内的 {@link ApprovalStore} 实现使用。
     */
    static ApprovalRequest reconstruct(String id, ApprovalType type, String sessionId, String orderId,
                                       String amount, String reason, long createdAtMs,
                                       ApprovalStatus status, String operator, String decisionNote, long decidedAtMs,
                                       ExecutionStatus executionStatus, String executionFailureReason,
                                       int executionAttempts, String refundNo, String executedBy,
                                       long executedAtMs, WriteBackStatus writeBackStatus) {
        ApprovalRequest req = new ApprovalRequest(
            id, type, sessionId, orderId, amount, reason, createdAtMs, refundNo);
        req.status = status;
        req.operator = operator;
        req.decisionNote = decisionNote;
        req.decidedAtMs = decidedAtMs;
        req.executionStatus = executionStatus;
        req.executionFailureReason = executionFailureReason;
        req.executionAttempts = executionAttempts;
        req.executedBy = executedBy;
        req.executedAtMs = executedAtMs;
        req.writeBackStatus = writeBackStatus;
        return req;
    }
}
