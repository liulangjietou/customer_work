package com.richard.fyoung.customeradmin.tenant.offboarding.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** 擦除申请。 */
public record EraseApplyRequest(
    @NotBlank(message = "请填写擦除依据")
    @Size(max = 500, message = "擦除依据不能超过 500 字") String reason) {
}
