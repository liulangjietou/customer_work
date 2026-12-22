package com.richard.fyoung.customeradmin.ticket.dto;

import jakarta.validation.constraints.Size;

/**
 * 通过 / 登记完成时的可选处理说明；长度与客服端列宽一致。
 * @author owlzhangfq@gmail.com
 */
public record AfterSalesHandleRequest(@Size(max = 500, message = "处理说明不能超过 500 字") String note) {
}
