package com.richard.fyoung.customerwork.capability.approval;

/**
 * 执行结果写回业务单据（如售后工单）的进度。
 * @author owlzhangfq@gmail.com
 */
public enum WriteBackStatus {
    /** 尚未执行，或没有关联业务单据，不需要写回。 */
    NONE,
    /** 款项已付出，业务单据尚未同步。 */
    PENDING,
    /** 业务单据已同步。 */
    SYNCED
}
