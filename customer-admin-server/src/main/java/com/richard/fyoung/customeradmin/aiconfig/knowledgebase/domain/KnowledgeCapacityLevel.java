package com.richard.fyoung.customeradmin.aiconfig.knowledgebase.domain;

/**
 * 某个版本的可检索分片量相对单次检索上限的位置。
 * @author owlzhangfq@gmail.com
 */
public enum KnowledgeCapacityLevel {
    /** 在上限以内。 */
    NORMAL,
    /** 接近上限，再增加内容就会检索不全。 */
    NEAR_LIMIT,
    /** 超出上限，超出部分检索不到。 */
    OVER_LIMIT;

    private static final double NEAR_LIMIT_RATIO = 0.8;

    /** 按分片量与上限判定。 */
    public static KnowledgeCapacityLevel of(long chunkCount, int scanLimit) {
        if (chunkCount > scanLimit) {
            return OVER_LIMIT;
        }
        return chunkCount >= scanLimit * NEAR_LIMIT_RATIO ? NEAR_LIMIT : NORMAL;
    }
}
