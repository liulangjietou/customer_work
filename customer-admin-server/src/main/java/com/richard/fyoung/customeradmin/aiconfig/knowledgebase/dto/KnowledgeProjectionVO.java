package com.richard.fyoung.customeradmin.aiconfig.knowledgebase.dto;

import com.richard.fyoung.customerwork.data.knowledge.KnowledgeProjectionStatus;

/**
 * 某个版本在客服端库的发布状态；从未发布过的版本没有对应记录。
 *
 * @param versionId  知识库版本主键
 * @param status     READY 可读，BLOCKED 已停止（权限或文档变化后需重新发布）
 * @param serving    是否为客服检索当前使用的版本
 * @param chunkCount 已写入的分片数
 * @param syncedAtMs 最近一次发布时间
 * @author owlzhangfq@gmail.com
 */
public record KnowledgeProjectionVO(Long versionId, KnowledgeProjectionStatus status, boolean serving,
                                    Integer chunkCount, Long syncedAtMs) {
}
