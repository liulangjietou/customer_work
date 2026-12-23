package com.richard.fyoung.customerwork.data.order;

import java.util.List;

/**
 * 订单状态字面量（{@code cw_order.status} 列存的值）。
 *
 * <p>取消状态此前在订单目录服务与订单工具后端各写一份中文字面量：两处必须逐字相同，
 * 差一个字就是"工具说取消成功、列表里还是待发货"，SQL 不会报错。</p>
 *
 * @author owlzhangfq@gmail.com
 */
public final class OrderStatuses {

    public static final String PENDING_PAYMENT = "待支付";
    public static final String PAID = "已支付";
    public static final String PENDING_SHIPMENT = "待发货";
    public static final String SHIPPED = "已发货";
    public static final String RECEIVED = "已签收";
    public static final String CANCELLED = "已取消";
    public static final String REFUNDED = "已退款";

    /** 允许用户自助取消的状态：已发货之后只能走售后，不能直接取消。 */
    public static final List<String> CANCELLABLE = List.of(PENDING_PAYMENT, PAID, PENDING_SHIPMENT);

    /** 允许用户自助改址的状态：发货之后改库里的地址不会改变包裹去向，只会让用户以为改成了。 */
    public static final List<String> ADDRESS_EDITABLE_BY_USER = List.of(PENDING_PAYMENT, PAID, PENDING_SHIPMENT);

    /** 坐席比用户多一种“已发货”：坐席可以先联系承运方改派，再回来登记；签收、取消、退款之后谁都不能改。 */
    public static final List<String> ADDRESS_EDITABLE_BY_AGENT =
        List.of(PENDING_PAYMENT, PAID, PENDING_SHIPMENT, SHIPPED);

    private OrderStatuses() {
    }
}
