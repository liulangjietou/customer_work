package com.richard.fyoung.customerwork.capability.aftersales;

/**
 * 一件等待人工处理的售后事项（只含定位信息，不带客户原话与个人资料，可安全进入通知通道）。
 *
 * @param kind        事项类型
 * @param referenceNo 审批单号 / 售后工单号 / 发票申请编号
 * @param orderId     关联订单号
 * @param createdAtMs 产生时间
 * @author owlzhangfq@gmail.com
 */
public record PendingWork(Kind kind, String referenceNo, String orderId, long createdAtMs) {

    /** 事项类型及通知文案用名。 */
    public enum Kind {
        REFUND_APPROVAL("退款审批"),
        RETURN("退货申请"),
        EXCHANGE("换货申请"),
        INVOICE("发票申请");

        private final String label;

        Kind(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }
}
