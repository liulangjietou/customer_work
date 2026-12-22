package com.richard.fyoung.customeradmin.aiconfig.knowledgebase.dto;

/**
 * 一次发布的结果。
 *
 * @param chunkCount        写入客服端库的分片数
 * @param publicChunkCount  其中客户可检索的分片数；为 0 时发布成功但客服查不到任何内容
 * @param skippedChunkCount 因缺少可用向量而未写入的分片数
 * @author owlzhangfq@gmail.com
 */
public record KnowledgeProjectionResult(int chunkCount, int publicChunkCount, int skippedChunkCount) {
}
