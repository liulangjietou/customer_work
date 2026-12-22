package com.richard.fyoung.customeradmin.ticket.dto;

/**
 * 发票申请。
 * @author owlzhangfq@gmail.com
 */
public record InvoiceRequestVO(Long id, String orderId, String invoiceTitle, String status, String invoiceNo,
                               String operator, String handleNote, long createdAtMs, long handledAtMs) {
}
