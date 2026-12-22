package com.richard.fyoung.customeradmin.ticket.dto;

/**
 * 售后处理台待办数量（对应 8080 的 {@code /after-sales/summary}）。
 * @author owlzhangfq@gmail.com
 */
public record AfterSalesSummaryVO(long approvals, long requests, long invoices) {
}
