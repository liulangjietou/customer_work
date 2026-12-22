package com.richard.fyoung.customerwork.capability.aftersales;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.function.Consumer;

/**
 * 把待处理售后事项分发给全部提醒实现。监听器在分发时才解析，避免与依赖业务服务的实现形成循环装配。
 * @author owlzhangfq@gmail.com
 */
@Component
public class PendingWorkPublisher {

    private static final Logger log = LoggerFactory.getLogger(PendingWorkPublisher.class);

    private final ObjectProvider<PendingWorkListener> listeners;

    public PendingWorkPublisher(ObjectProvider<PendingWorkListener> listeners) {
        this.listeners = listeners;
    }

    public void pending(PendingWork work) {
        dispatch(work, listener -> listener.onPending(work));
    }

    public void overdue(PendingWork work) {
        dispatch(work, listener -> listener.onOverdue(work));
    }

    /** 单个提醒通道失败不影响其他通道，也不影响已经落库的单据。 */
    private void dispatch(PendingWork work, Consumer<PendingWorkListener> action) {
        listeners.orderedStream().forEach(listener -> {
            try {
                action.accept(listener);
            } catch (Exception e) {
                log.error("pending work reminder failed, errorCode={}, kind={}, ref={}, listener={}",
                    "AFTERSALES-REMIND-FAIL", work.kind(), work.referenceNo(), listener.getClass().getSimpleName(), e);
            }
        });
    }
}
