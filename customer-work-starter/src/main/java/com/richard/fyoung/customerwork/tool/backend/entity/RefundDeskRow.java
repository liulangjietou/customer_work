package com.richard.fyoung.customerwork.tool.backend.entity;

import lombok.Data;
import lombok.EqualsAndHashCode;

/**
 * 坐席处理台的售后工单行：工单字段加关联审批单号。
 * @author owlzhangfq@gmail.com
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class RefundDeskRow extends RefundDO {

    /** 关联审批单号；为空表示该工单不经审批、可在处理台直接处理。 */
    private String approvalId;
}
