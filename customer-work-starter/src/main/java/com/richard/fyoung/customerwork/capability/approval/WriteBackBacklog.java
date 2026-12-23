package com.richard.fyoung.customerwork.capability.approval;

/**
 * 待同步积压：全部租户合计。
 *
 * @param count              待同步单数
 * @param oldestExecutedAtMs 其中最早一笔的执行时间；没有积压时为 0
 * @author owlzhangfq@gmail.com
 */
public record WriteBackBacklog(long count, long oldestExecutedAtMs) {

    public static final WriteBackBacklog EMPTY = new WriteBackBacklog(0, 0);
}
