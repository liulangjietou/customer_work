package com.richard.fyoung.customerwork.core.memory;

import com.richard.fyoung.customerwork.data.knowledge.VectorMath;
import com.richard.fyoung.customerwork.data.knowledge.embedding.EmbeddingClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 给长期记忆加上按意思召回（{@code customer-work.memory.semantic-recall-enabled=true} 时装配）。
 *
 * <p>字面命中的结果仍排在最前，名额没用完才用向量相似度补齐——共享关键词的问法本来就准，
 * 不该因为换了策略而退步；补齐的是「忌口」问「过敏」这类没有共同字词的问法。</p>
 *
 * <p>向量缓存在进程内、不落库：同一条记忆只在本进程第一次召回时计算一次，重启后重新计算。
 * 因此候选条数要有上限，它决定了一个用户首次召回时最多向量化多少条。
 * 向量服务异常时退回字面结果，不影响对话。</p>
 *
 * @author owlzhangfq@gmail.com
 */
public class SemanticLongTermMemoryStore implements LongTermMemoryStore {

    private static final Logger log = LoggerFactory.getLogger(SemanticLongTermMemoryStore.class);

    /** 进程内最多缓存的向量条数（1024 维约 4KB 一条，合计约 8MB）。 */
    private static final int VECTOR_CACHE_SIZE = 2000;

    private final LongTermMemoryStore delegate;
    private final EmbeddingClient embeddingClient;
    private final int candidateLimit;
    private final double minScore;
    private final Map<VectorKey, float[]> vectors = Collections.synchronizedMap(
        new LinkedHashMap<>(16, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<VectorKey, float[]> eldest) {
                return size() > VECTOR_CACHE_SIZE;
            }
        });

    public SemanticLongTermMemoryStore(LongTermMemoryStore delegate, EmbeddingClient embeddingClient,
                                       int candidateLimit, double minScore) {
        this.delegate = delegate;
        this.embeddingClient = embeddingClient;
        this.candidateLimit = Math.max(1, candidateLimit);
        this.minScore = minScore;
    }

    @Override
    public List<String> recall(String scopeId, String query, int topK) {
        int limit = Math.max(1, topK);
        List<String> literal = delegate.recall(scopeId, query, limit);
        if (query == null || query.isBlank() || literal.size() >= limit) {
            return literal;
        }
        try {
            Set<String> merged = new LinkedHashSet<>(literal);
            List<String> candidates = delegate.list(scopeId, candidateLimit).stream()
                .filter(fact -> !merged.contains(fact)).toList();
            semanticMatches(scopeId, query, candidates).stream()
                .limit(limit - merged.size())
                .forEach(merged::add);
            return List.copyOf(merged);
        } catch (Exception e) {
            log.error("semantic memory recall failed, fallback to literal, code={}, scopeId={}",
                "LTM-SEMANTIC-RECALL-FAIL", scopeId, e);
            return literal;
        }
    }

    private List<String> semanticMatches(String scopeId, String query, List<String> candidates) {
        if (candidates.isEmpty()) {
            return List.of();
        }
        Map<String, float[]> factVectors = vectorsOf(scopeId, candidates);
        float[] queryVector = embeddingClient.embedQuery(query);
        return candidates.stream()
            .map(fact -> Map.entry(fact, VectorMath.cosine(queryVector, factVectors.get(fact))))
            .filter(entry -> entry.getValue() >= minScore)
            .sorted(Map.Entry.comparingByValue(Comparator.reverseOrder()))
            .map(Map.Entry::getKey)
            .toList();
    }

    /** 取候选的向量，缓存里没有的一次性批量计算。 */
    private Map<String, float[]> vectorsOf(String scopeId, List<String> facts) {
        Map<String, float[]> result = new HashMap<>();
        List<String> missing = new ArrayList<>();
        for (String fact : facts) {
            float[] cached = vectors.get(new VectorKey(scopeId, fact));
            if (cached == null) {
                missing.add(fact);
            } else {
                result.put(fact, cached);
            }
        }
        if (missing.isEmpty()) {
            return result;
        }
        List<float[]> computed = embeddingClient.embedDocuments(missing);
        if (computed.size() != missing.size()) {
            throw new IllegalStateException("embedding result size mismatch: expected "
                + missing.size() + ", got " + computed.size());
        }
        for (int i = 0; i < missing.size(); i++) {
            result.put(missing.get(i), computed.get(i));
            vectors.put(new VectorKey(scopeId, missing.get(i)), computed.get(i));
        }
        return result;
    }

    @Override
    public void add(String scopeId, String fact) {
        delegate.add(scopeId, fact);
    }

    @Override
    public List<String> list(String scopeId, int limit) {
        return delegate.list(scopeId, limit);
    }

    @Override
    public void clear(String scopeId) {
        forgetVectors(scopeId);
        delegate.clear(scopeId);
    }

    @Override
    public void erase(String scopeId) {
        forgetVectors(scopeId);
        delegate.erase(scopeId);
    }

    @Override
    public boolean eraseFact(String scopeId, String fact) {
        if (fact != null) {
            vectors.remove(new VectorKey(scopeId, fact.trim()));
        }
        return delegate.eraseFact(scopeId, fact);
    }

    @Override
    public int size(String scopeId) {
        return delegate.size(scopeId);
    }

    /** 用户清除记忆时缓存键里的原文也要一并清掉。 */
    private void forgetVectors(String scopeId) {
        synchronized (vectors) {
            vectors.keySet().removeIf(key -> key.scopeId().equals(scopeId));
        }
    }

    private record VectorKey(String scopeId, String fact) {
    }
}
