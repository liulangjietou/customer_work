package com.richard.fyoung.customerwork.core.memory;

import com.richard.fyoung.customerwork.data.knowledge.embedding.EmbeddingClient;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 长期记忆按意思召回：用二维向量模拟语义远近，只验证合并、门槛、缓存与降级逻辑，不代表真实模型的召回质量。
 *
 * @author owlzhangfq@gmail.com
 */
class SemanticLongTermMemoryStoreTest {

    private static final String SCOPE = "scope-1";
    private static final String ALLERGY = "用户对海鲜过敏";
    private static final String EXPRESS = "用户偏好顺丰快递";
    private static final String FOOD_QUERY = "有什么忌口要留意";

    private final LongTermMemoryStore delegate = new InMemoryLongTermMemoryStore();
    private StubEmbedding embedding;
    private SemanticLongTermMemoryStore store;

    @BeforeEach
    void setUp() {
        embedding = new StubEmbedding(Map.of(
            ALLERGY, new float[] {1f, 0f},
            EXPRESS, new float[] {0f, 1f},
            FOOD_QUERY, new float[] {0.9f, 0.1f},
            "顺丰还是忌口", new float[] {0.9f, 0.1f}));
        store = new SemanticLongTermMemoryStore(delegate, embedding, 100, 0.5);
        store.add(SCOPE, ALLERGY);
        store.add(SCOPE, EXPRESS);
    }

    @Test
    void recall_shouldFindParaphraseWithoutSharedWords() {
        assertTrue(delegate.recall(SCOPE, FOOD_QUERY, 3).isEmpty(), "前提：字面召回找不到");

        assertEquals(List.of(ALLERGY), store.recall(SCOPE, FOOD_QUERY, 3), "不相关的记忆不能凑数");
    }

    @Test
    void recall_shouldKeepLiteralMatchFirstThenFillBySimilarity() {
        assertEquals(List.of(EXPRESS, ALLERGY), store.recall(SCOPE, "顺丰还是忌口", 3));
    }

    @Test
    void recall_shouldNotCallEmbeddingWhenLiteralMatchesAreEnough() {
        assertEquals(List.of(EXPRESS), store.recall(SCOPE, "顺丰还是忌口", 1));
        assertEquals(0, embedding.queries);
    }

    @Test
    void recall_shouldEmbedEachFactOnceAndForgetVectorsAfterErase() {
        store.recall(SCOPE, FOOD_QUERY, 3);
        store.recall(SCOPE, FOOD_QUERY, 3);
        assertEquals(2, embedding.embedded.size(), "同一条记忆只计算一次");

        store.eraseFact(SCOPE, ALLERGY);
        assertTrue(store.recall(SCOPE, FOOD_QUERY, 3).isEmpty());
        store.add(SCOPE, ALLERGY);
        store.recall(SCOPE, FOOD_QUERY, 3);
        assertEquals(3, embedding.embedded.size(), "删除时向量缓存也要清掉");

        store.erase(SCOPE);
        assertEquals(0, store.size(SCOPE));
        store.add(SCOPE, EXPRESS);
        store.recall(SCOPE, FOOD_QUERY, 3);
        assertEquals(4, embedding.embedded.size());
    }

    @Test
    void recall_shouldFallBackToLiteralWhenEmbeddingFails() {
        embedding.failing = true;

        assertEquals(List.of(EXPRESS), store.recall(SCOPE, "顺丰还是忌口", 3));
    }

    @Test
    void recall_shouldIgnoreOtherScopes() {
        assertTrue(store.recall("scope-2", FOOD_QUERY, 3).isEmpty());
    }

    private static class StubEmbedding implements EmbeddingClient {
        private final Map<String, float[]> vectors;
        private final List<String> embedded = new ArrayList<>();
        private int queries;
        private boolean failing;

        StubEmbedding(Map<String, float[]> vectors) {
            this.vectors = vectors;
        }

        @Override
        public List<float[]> embedDocuments(List<String> texts) {
            if (failing) {
                throw new IllegalStateException("embedding unavailable");
            }
            embedded.addAll(texts);
            return texts.stream().map(vectors::get).toList();
        }

        @Override
        public float[] embedQuery(String text) {
            queries++;
            return vectors.get(text);
        }

        @Override
        public int dimensions() {
            return 2;
        }

        @Override
        public String modelName() {
            return "stub";
        }
    }
}
