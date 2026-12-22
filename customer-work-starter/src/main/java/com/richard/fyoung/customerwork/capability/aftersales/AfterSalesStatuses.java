package com.richard.fyoung.customerwork.capability.aftersales;

/**
 * 售后工单（{@code cw_refund}）与发票申请（{@code cw_invoice_request}）的类型和状态取值。
 *
 * <p>工单：PENDING → APPROVED → COMPLETED，或 PENDING → DENIED。
 * 发票：PENDING → ISSUED，或 PENDING → REJECTED。</p>
 * @author owlzhangfq@gmail.com
 */
public final class AfterSalesStatuses {

    public static final String TYPE_REFUND = "REFUND";
    public static final String TYPE_RETURN = "RETURN";
    public static final String TYPE_EXCHANGE = "EXCHANGE";

    public static final String PENDING = "PENDING";
    public static final String APPROVED = "APPROVED";
    public static final String DENIED = "DENIED";
    /** 退款已付出 / 退货已验收 / 换货已发出。 */
    public static final String COMPLETED = "COMPLETED";

    public static final String INVOICE_ISSUED = "ISSUED";
    public static final String INVOICE_REJECTED = "REJECTED";

    private AfterSalesStatuses() {
    }
}
