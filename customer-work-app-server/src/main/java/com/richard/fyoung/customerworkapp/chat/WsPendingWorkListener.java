package com.richard.fyoung.customerworkapp.chat;

import com.richard.fyoung.customerwork.capability.aftersales.PendingWork;
import com.richard.fyoung.customerwork.capability.aftersales.PendingWorkListener;
import com.richard.fyoung.customerwork.infra.ws.WsFrame;
import com.richard.fyoung.customerwork.infra.ws.WsSessionRegistry;
import org.springframework.stereotype.Component;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 售后待办的站内提醒：向当前租户的在线坐席广播，后台页面据此刷新待办数。
 * @author owlzhangfq@gmail.com
 */
@Component
public class WsPendingWorkListener implements PendingWorkListener {

    private static final String KEY_KIND = "kind";
    private static final String KEY_REFERENCE_NO = "referenceNo";
    private static final String KEY_ORDER_ID = "orderId";
    private static final String KEY_OVERDUE = "overdue";

    private final WsSessionRegistry registry;

    public WsPendingWorkListener(WsSessionRegistry registry) {
        this.registry = registry;
    }

    @Override
    public void onPending(PendingWork work) {
        broadcast(work, false);
    }

    @Override
    public void onOverdue(PendingWork work) {
        broadcast(work, true);
    }

    private void broadcast(PendingWork work, boolean overdue) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put(KEY_KIND, work.kind().name());
        data.put(KEY_REFERENCE_NO, work.referenceNo());
        data.put(KEY_ORDER_ID, work.orderId());
        data.put(KEY_OVERDUE, overdue);
        data.put(WsFrame.KEY_TS, work.createdAtMs());
        registry.broadcastToAgents(WsFrame.afterSalesPending(data));
    }
}
