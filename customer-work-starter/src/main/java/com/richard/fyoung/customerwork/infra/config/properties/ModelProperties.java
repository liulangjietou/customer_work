package com.richard.fyoung.customerwork.infra.config.properties;

import com.richard.fyoung.customerwork.infra.config.ModelSampling;
import lombok.AccessLevel;
import lombok.Data;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 模型层配置。生产建议用环境变量 {@code DASHSCOPE_API_KEY} 注入密钥。 */
@Data
public class ModelProperties {
    /** 模型厂商：dashscope（百炼）| openai | anthropic | gemini | ollama。 */
    private String provider = "dashscope";
    private String apiKey;
    private String name = "qwen-max";
    /**
     * 自定义端点；空串表示用厂商默认端点。
     *
     * <p>默认值是空串而非 {@code null}，与下面 {@code Fallback.baseUrl} /
     * {@code TieredRouting.baseUrl} 保持一致——同一语义的三个字段此前一个是 null、两个是空串，
     * 消费侧统一用 {@code StringUtils.hasText} 判空，两种取值行为等价，但不一致会让
     * "yml 里写不写这一项"产生看得见的差异（绑定结果不同）。</p>
     */
    private String baseUrl = "";
    private Double temperature = 0.3;
    private Integer maxTokens = 1500;
    private boolean stream = true;
    /** 采样 topP（GenerateOptions 高级）。 */
    private Double topP;
    /** 推理强度（reasoning effort）：low / medium / high（GenerateOptions 高级）。 */
    private String reasoningEffort;
    /** DashScope 联网搜索（仅 dashscope 生效）。 */
    private Boolean enableSearch;
    /** DashScope 深度思考（仅 dashscope 生效）。 */
    private Boolean enableThinking;
    /** Embedding 模型名（RAG 接百炼向量检索时使用）。 */
    private String embeddingName = "text-embedding-v3";
    /** 私有化兜底：主模型失败时切换到兜底模型。 */
    private final Fallback fallback = new Fallback();
    /** 模型调用重试（瞬时错误指数退避，提升高可用）。 */
    private final Retry retry = new Retry();
    /** 按难度分级路由：简单问题走便宜模型。 */
    private final TieredRouting tieredRouting = new TieredRouting();
    /** 模型自定义端点出网策略；运行时热配置不能覆盖此部署级信任边界。 */
    private final Egress egress = new Egress();
    /**
     * 最近一次热发布显式指定的采样参数，供评测指纹区分「运营改过」与「yml 基线」。
     * 不提供 getter / setter：它是运行事实，不能从 yml 绑定，也不进配置元数据。
     */
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private ModelSampling publishedSampling = ModelSampling.NONE;

    public ModelSampling publishedSampling() {
        return publishedSampling;
    }

    public void recordPublishedSampling(ModelSampling sampling) {
        this.publishedSampling = sampling;
    }

    @Data
    public static class Egress {
        /**
         * 自定义端点 host 白名单。空列表允许任意公网 host、仍拒绝内部地址；非空后切为严格名单。
         * 生产启用运行时配置时由启动门禁强制非空，避免 Nacos 写权限被用于重定向模型凭据。
         */
        private List<String> allowedHosts = new ArrayList<>();
    }

    /**
     * 分级路由：一句"运费怎么算"和一场多轮投诉处理不该花同样的钱。
     *
     * <p>与 {@link Fallback} 是两件事：那个回答"主模型挂了用谁"，这个回答"这问题值得用多贵的模型"。
     * 默认关闭；判定策略见 {@code ModelTierPolicy}，只有"单轮且简短"才降级，刻意保守。</p>
     */
    @Data
    public static class TieredRouting {
        private boolean enabled = false;
        /** 经济档厂商；与主模型同厂商时可只改 name。 */
        private String provider = "dashscope";
        /** 经济档模型名，默认 qwen-turbo（比 qwen-max 便宜一个量级）。 */
        private String name = "qwen-turbo";
        private String apiKey = "";
        private String baseUrl = "";
        /**
         * 走经济档允许的最大消息条数（含系统提示与历史）。
         *
         * <p>默认 4：系统提示 + 一问一答再留一条余量，基本等于"单轮"。
         * 轮数一多说明问题在推进、上下文在累积，便宜模型容易接不住。</p>
         */
        private int maxMessagesForEconomy = 4;
        /** 走经济档允许的最长用户输入字数。长问题信息量大、约束多，便宜模型容易漏掉一半要求。 */
        private int maxUserTextLengthForEconomy = 60;
    }

    @Data
    public static class Retry {
        private boolean enabled = false;
        private int maxAttempts = 2;
        private long backoffMs = 500;
    }

    @Data
    public static class Fallback {
        private boolean enabled = false;
        private String provider = "ollama";
        private String name = "qwen2.5";
        private String apiKey = "";
        private String baseUrl = "";
    }
}
