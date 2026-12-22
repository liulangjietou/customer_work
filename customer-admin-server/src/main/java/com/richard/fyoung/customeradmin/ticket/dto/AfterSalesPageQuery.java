package com.richard.fyoung.customeradmin.ticket.dto;

import lombok.Data;

/**
 * 售后处理台分页查询参数；{@code type} 只对售后申请有效。
 * @author owlzhangfq@gmail.com
 */
@Data
public class AfterSalesPageQuery {

    /** 申请类型：REFUND / RETURN / EXCHANGE。 */
    private String type;
    /** 状态（精确）。 */
    private String status;
    /** 订单号（精确）。 */
    private String orderId;
    /** 页码，从 1 开始。 */
    private Integer pageNum = 1;
    private Integer pageSize = 10;
}
