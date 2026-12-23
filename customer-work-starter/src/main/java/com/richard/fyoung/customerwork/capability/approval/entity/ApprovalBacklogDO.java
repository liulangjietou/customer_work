package com.richard.fyoung.customerwork.capability.approval.entity;

import lombok.Data;

/**
 * 待同步积压的聚合结果。
 * @author owlzhangfq@gmail.com
 */
@Data
public class ApprovalBacklogDO {

    /** 待同步单数。 */
    private long pendingCount;

    /** 最早一笔的执行时间戳（毫秒），没有积压时为 0。 */
    private long oldestExecutedAtMs;
}
