package com.richard.fyoung.customerwork.data.knowledge.embedding;

import com.richard.fyoung.customerwork.core.constant.KnowledgeProviders;
import com.richard.fyoung.customerwork.infra.config.ChatModelFactory;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.infra.config.properties.SemanticCacheProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.AnyNestedCondition;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Conditional;
import org.springframework.context.annotation.Configuration;

/**
 * 向量客户端的默认装配，语义缓存、受管知识库与长期记忆按意思召回共用。
 *
 * <p>此前它只在语义缓存开启时装配，于是只配 {@code rag.provider=managed} 会因为缺少向量客户端而启动失败，
 * 必须顺带打开一个不相干的缓存开关。使用方任一启用即装配；都没启用时不建用不上的 HTTP 客户端。</p>
 *
 * <p>API Key 每次现取，配合 Nacos 热更新与密钥轮换。端点与维度沿用
 * {@code customer-work.semantic-cache.embedding-*}。下游要换向量源，声明自己的
 * {@link EmbeddingClient} Bean 即可覆盖。</p>
 *
 * @author owlzhangfq@gmail.com
 */
@Configuration
public class EmbeddingClientConfig {

    private static final Logger log = LoggerFactory.getLogger(EmbeddingClientConfig.class);

    @Bean
    @ConditionalOnMissingBean(EmbeddingClient.class)
    @Conditional(EmbeddingRequired.class)
    public EmbeddingClient embeddingClient(CustomerWorkProperties properties) {
        SemanticCacheProperties embedding = properties.getSemanticCache();
        String modelName = properties.getModel().getEmbeddingName();
        log.info("embedding client: dashscope({}), dimensions={}", modelName, embedding.getEmbeddingDimensions());
        return new DashScopeEmbeddingClient(
            () -> ChatModelFactory.resolveDashScopeKey(properties.getModel().getApiKey()),
            embedding.getEmbeddingBaseUrl(),
            modelName,
            embedding.getEmbeddingDimensions(),
            embedding.getEmbeddingBatchSize());
    }

    /** 任一使用方启用即需要向量客户端。 */
    static class EmbeddingRequired extends AnyNestedCondition {

        EmbeddingRequired() {
            super(ConfigurationPhase.REGISTER_BEAN);
        }

        @ConditionalOnProperty(prefix = "customer-work.semantic-cache", name = "enabled", havingValue = "true")
        static class SemanticCacheEnabled {
        }

        @ConditionalOnProperty(prefix = "customer-work.rag", name = "provider", havingValue = KnowledgeProviders.MANAGED)
        static class ManagedKnowledgeSelected {
        }

        @ConditionalOnProperty(prefix = "customer-work.memory", name = "semantic-recall-enabled", havingValue = "true")
        static class SemanticMemoryRecallEnabled {
        }
    }
}
