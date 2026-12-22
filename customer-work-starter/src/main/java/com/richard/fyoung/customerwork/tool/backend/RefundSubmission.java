package com.richard.fyoung.customerwork.tool.backend;

/**
 * 退款申请的登记结果。
 *
 * @param refundNo 已持久化的售后工单号；后端不提供工单号时为 null，审批结论无法回写
 * @param message  返回给智能体的说明
 * @author owlzhangfq@gmail.com
 */
public record RefundSubmission(String refundNo, String message) {
}
