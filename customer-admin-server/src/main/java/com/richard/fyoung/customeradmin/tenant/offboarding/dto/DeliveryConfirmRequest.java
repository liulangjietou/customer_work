package com.richard.fyoung.customeradmin.tenant.offboarding.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** @param sha256 客户对收到的归档包自行计算并报回的 SHA-256 */
public record DeliveryConfirmRequest(
    @NotBlank(message = "请填写客户报回的 SHA-256")
    @Pattern(regexp = "^\\s*[0-9a-fA-F]{64}\\s*$", message = "SHA-256 应为 64 位十六进制")
    String sha256) {
}
