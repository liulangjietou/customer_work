package com.richard.fyoung.customeradmin.aiconfig.knowledgebase.dto;

import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.domain.KnowledgeCapacityLevel;

/**
 * 发布前核对：该版本发布后客户可检索多少分片，是否超出单次检索能扫描的上限。
 *
 * @param publicChunkCount 客户可检索的分片数
 * @param scanLimit        单次检索最多扫描的分片数
 * @param level            相对上限的位置
 * @author owlzhangfq@gmail.com
 */
public record KnowledgePublishCheckVO(long publicChunkCount, int scanLimit, KnowledgeCapacityLevel level) {
}
