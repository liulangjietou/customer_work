package com.richard.fyoung.customerwork.capability.aftersales;

/**
 * 待处理售后事项的提醒扩展点（站内推送、企业 IM 通知等）。
 *
 * <p>提醒是旁路：实现抛出的异常由 {@link PendingWorkPublisher} 吞掉并记日志，不影响单据本身。</p>
 * @author owlzhangfq@gmail.com
 */
public interface PendingWorkListener {

    /** 新事项进入待处理。 */
    void onPending(PendingWork work);

    /** 事项超过配置时长仍未处理，每件只触发一次。 */
    default void onOverdue(PendingWork work) {
    }
}
