package com.richard.fyoung.customerwork.capability.aftersales;

import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.infra.notification.NotificationChannel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * 把待处理售后事项推送到配置的值班接收方（{@code human-approval.notify-target}，未配置则不推送）。
 *
 * <p>只发事项类型、单号与订单号，不带客户原话和金额：接收方通常是群或第三方 IM。</p>
 * @author owlzhangfq@gmail.com
 */
@Component
public class PendingWorkNotificationListener implements PendingWorkListener {

    private static final Logger log = LoggerFactory.getLogger(PendingWorkNotificationListener.class);

    private final CustomerWorkProperties properties;
    private final ObjectProvider<NotificationChannel> channelProvider;

    public PendingWorkNotificationListener(CustomerWorkProperties properties,
                                           ObjectProvider<NotificationChannel> channelProvider) {
        this.properties = properties;
        this.channelProvider = channelProvider;
    }

    @Override
    public void onPending(PendingWork work) {
        push("pending", work, "【售后待办】新的" + work.kind().label() + "待处理");
    }

    @Override
    public void onOverdue(PendingWork work) {
        push("overdue", work, "【售后超时】" + work.kind().label() + "超过时限仍未处理");
    }

    private void push(String event, PendingWork work, String title) {
        String target = properties.getHumanApproval().getNotifyTarget();
        NotificationChannel channel = channelProvider.getIfAvailable();
        if (!StringUtils.hasText(target) || channel == null) {
            return;
        }
        channel.push(event + ":" + work.referenceNo(), target,
                title + "：单号 " + work.referenceNo() + "，订单 " + work.orderId() + "。请到后台“售后处理”查看。")
            .subscribe(null, error -> log.error("pending work push failed, errorCode={}, kind={}, ref={}",
                "AFTERSALES-REMIND-PUSH-FAIL", work.kind(), work.referenceNo(), error));
    }
}
