package com.richard.fyoung.customeradmin.ticket.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * 拒绝 / 驳回原因，必填：用户查询进度时会看到处理结果。
 * @author owlzhangfq@gmail.com
 */
public record AfterSalesRejectRequest(@NotBlank(message = "请填写原因") @Size(max = 500, message = "原因不能超过 500 字") String note) {
}
