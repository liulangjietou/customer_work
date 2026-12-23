package com.richard.fyoung.customeradmin.aiconfig.knowledgebase.runtime;

import java.util.PriorityQueue;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.domain.KnowledgeDocumentAccessPolicy;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.entity.AiKnowledgeBaseVersion;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.entity.AiKnowledgeBaseVersionDocument;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.entity.AiKnowledgeDocumentChunk;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.entity.AiKnowledgeDocumentRevision;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.mapper.AiKnowledgeBaseVersionDocumentMapper;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.mapper.AiKnowledgeDocumentChunkMapper;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.mapper.AiKnowledgeDocumentRevisionMapper;
import com.richard.fyoung.customerwork.data.knowledge.VectorMath;
import com.richard.fyoung.customerwork.data.knowledge.embedding.EmbeddingClient;
import com.richard.fyoung.customerwork.data.rag.search.KnowledgeDocumentReference;
import com.richard.fyoung.customerwork.data.rag.search.KnowledgeNode;
import com.richard.fyoung.customerwork.safety.security.AgentInvocationIdentity;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.CollectionUtils;

/** 对不可变知识库版本执行本地向量检索，并在读取正文前实施文档 ACL。 */
@Component
public class ManagedKnowledgeSearchService {

    private static final Logger log = LoggerFactory.getLogger(ManagedKnowledgeSearchService.class);
    private static final int DEFAULT_TOP_N = 5;
    private static final int BATCH_SIZE = 500;
    /** 分数高的在前，同分按入库先后，保证同一查询的结果顺序稳定。 */
    private static final Comparator<ScoredChunk> RANKING =
        Comparator.comparing(ScoredChunk::score).reversed().thenComparing(ScoredChunk::chunkId);

    private final AiKnowledgeBaseVersionDocumentMapper memberMapper;
    private final AiKnowledgeDocumentRevisionMapper revisionMapper;
    private final AiKnowledgeDocumentChunkMapper chunkMapper;
    private final EmbeddingClient embeddingClient;
    private final ObjectMapper objectMapper;
    private final KnowledgeDocumentAccessPolicy accessPolicy;

    public ManagedKnowledgeSearchService(AiKnowledgeBaseVersionDocumentMapper memberMapper,
                                         AiKnowledgeDocumentRevisionMapper revisionMapper,
                                         AiKnowledgeDocumentChunkMapper chunkMapper,
                                         EmbeddingClient embeddingClient,
                                         ObjectMapper objectMapper) {
        this.memberMapper = memberMapper;
        this.revisionMapper = revisionMapper;
        this.chunkMapper = chunkMapper;
        this.embeddingClient = embeddingClient;
        this.objectMapper = objectMapper;
        this.accessPolicy = new KnowledgeDocumentAccessPolicy(objectMapper);
    }

    public List<KnowledgeNode> search(String knowledgeBaseName,
                                      AiKnowledgeBaseVersion version,
                                      String query,
                                      AgentInvocationIdentity identity) {
        List<AiKnowledgeBaseVersionDocument> members = memberMapper.selectList(
            new LambdaQueryWrapper<AiKnowledgeBaseVersionDocument>()
                .eq(AiKnowledgeBaseVersionDocument::getKnowledgeBaseVersionId, version.getId()));
        if (CollectionUtils.isEmpty(members)) {
            return List.of();
        }
        Map<Long, AiKnowledgeBaseVersionDocument> memberByRevision = members.stream()
            .collect(Collectors.toMap(AiKnowledgeBaseVersionDocument::getDocumentRevisionId,
                Function.identity()));
        List<AiKnowledgeDocumentRevision> authorized = revisionMapper
            .selectBatchIds(memberByRevision.keySet()).stream()
            .filter(revision -> accessPolicy.allowed(revision, identity))
            .toList();
        if (CollectionUtils.isEmpty(authorized)) {
            return List.of();
        }
        Set<Long> authorizedIds = authorized.stream().map(AiKnowledgeDocumentRevision::getId)
            .collect(Collectors.toSet());
        float[] queryVector = embeddingClient.embedQuery(query);
        BigDecimal threshold = version.getScoreThreshold() == null
            ? BigDecimal.ZERO : version.getScoreThreshold();
        int topN = version.getTopN() == null || version.getTopN() <= 0
            ? DEFAULT_TOP_N : version.getTopN();
        return materialize(knowledgeBaseName, version, memberByRevision, authorizedIds,
            topMatches(authorizedIds, queryVector, threshold, topN));
    }

    /** 分批只读标识与向量并打分，内存里始终只有一批向量和 topN 条结果，与文档总量无关。 */
    private List<ScoredChunk> topMatches(Set<Long> authorizedIds, float[] queryVector,
                                         BigDecimal threshold, int topN) {
        PriorityQueue<ScoredChunk> heap = new PriorityQueue<>(RANKING.reversed());
        long afterId = 0L;
        List<AiKnowledgeDocumentChunk> batch;
        do {
            batch = chunkMapper.selectList(new LambdaQueryWrapper<AiKnowledgeDocumentChunk>()
                .select(AiKnowledgeDocumentChunk::getId, AiKnowledgeDocumentChunk::getDocumentRevisionId,
                    AiKnowledgeDocumentChunk::getEmbedding)
                .in(AiKnowledgeDocumentChunk::getDocumentRevisionId, authorizedIds)
                .gt(AiKnowledgeDocumentChunk::getId, afterId)
                .orderByAsc(AiKnowledgeDocumentChunk::getId)
                .last("LIMIT " + BATCH_SIZE));
            for (AiKnowledgeDocumentChunk chunk : batch) {
                afterId = Math.max(afterId, chunk.getId());
                BigDecimal score = score(chunk, queryVector);
                if (score.compareTo(threshold) < 0) {
                    continue;
                }
                heap.offer(new ScoredChunk(chunk.getId(), score));
                if (heap.size() > topN) {
                    heap.poll();
                }
            }
        } while (batch.size() == BATCH_SIZE);
        return heap.stream().sorted(RANKING).toList();
    }

    /** 命中确定后才回查正文，并再次约束到已授权修订，避免自定义 Mapper 忽略条件时带出未授权正文。 */
    private List<KnowledgeNode> materialize(String knowledgeBaseName, AiKnowledgeBaseVersion version,
                                            Map<Long, AiKnowledgeBaseVersionDocument> memberByRevision,
                                            Set<Long> authorizedIds, List<ScoredChunk> matches) {
        if (matches.isEmpty()) {
            return List.of();
        }
        Map<Long, AiKnowledgeDocumentChunk> chunks = chunkMapper
            .selectBatchIds(matches.stream().map(ScoredChunk::chunkId).toList()).stream()
            .filter(chunk -> authorizedIds.contains(chunk.getDocumentRevisionId()))
            .collect(Collectors.toMap(AiKnowledgeDocumentChunk::getId, Function.identity()));
        return matches.stream().filter(match -> chunks.containsKey(match.chunkId())).map(match -> {
            AiKnowledgeDocumentChunk chunk = chunks.get(match.chunkId());
            return new KnowledgeNode(knowledgeBaseName, chunk.getContent(), match.score(),
                memberByRevision.get(chunk.getDocumentRevisionId()).getExternalId(), String.valueOf(chunk.getId()),
                new KnowledgeDocumentReference(version.getKnowledgeBaseId(), version.getId(),
                    chunk.getDocumentRevisionId(), chunk.getId()));
        }).toList();
    }

    private BigDecimal score(AiKnowledgeDocumentChunk chunk, float[] queryVector) {
        double raw = VectorMath.cosine(queryVector, parseVector(chunk.getEmbedding()));
        return BigDecimal.valueOf(raw).setScale(6, RoundingMode.HALF_UP);
    }

    private float[] parseVector(String json) {
        try {
            return objectMapper.readValue(json, float[].class);
        } catch (Exception e) {
            log.error("knowledge embedding parse failed, errorCode={}, vectorLength={}",
                "KB-VECTOR-PARSE-FAILED", json == null ? 0 : json.length(), e);
            return new float[0];
        }
    }

    private record ScoredChunk(Long chunkId, BigDecimal score) {
    }
}
