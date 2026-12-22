package com.richard.fyoung.customeradmin.ticket.dto;

/**
 * 退款 / 退货 / 换货申请；{@code approvalId} 非空时只能在退款审批中处理。
 * @author owlzhangfq@gmail.com
 */
public record AfterSalesRequestVO(String refundNo, String orderId, String type, String status, String amount,
                                  String reason, String newSpec, String operator, String handleNote,
                                  long createdAtMs, long handledAtMs, String approvalId) {
}
