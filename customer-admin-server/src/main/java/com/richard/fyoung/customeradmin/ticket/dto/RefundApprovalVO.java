package com.richard.fyoung.customeradmin.ticket.dto;

/**
 * 退款审批单；字段与 8080 坐席接口一致。
 * @author owlzhangfq@gmail.com
 */
public record RefundApprovalVO(String id, String refundNo, String sessionId, String orderId, String amount,
                               String reason, String status, String operator, String decisionNote,
                               long createdAtMs, long decidedAtMs, String executionStatus,
                               String executionFailureReason, int executionAttempts,
                               String writeBackStatus) {
}
