package com.richard.fyoung.customeradmin.ticket.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 登记发票已开具。
 * @author owlzhangfq@gmail.com
 */
public record InvoiceIssueRequest(@NotBlank(message = "请填写发票号码") @Size(max = 64, message = "发票号码不能超过 64 字") String invoiceNo,
    @Size(max = 500, message = "处理说明不能超过 500 字") String note) {
}
