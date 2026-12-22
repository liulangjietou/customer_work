package com.richard.fyoung.customerwork.infra.config;

import io.agentscope.core.message.Msg;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import reactor.core.publisher.Flux;

import java.util.List;

/**
 * 单个智能体对模型调用的调整：采样参数与失败重试。
 *
 * <p>后台工作台与草稿试用用它包装现成的模型链，让运营在后台看到的行为与发布到客服端之后一致。
 * 包在整条链（含主备、策略路由）外面，因此对每个候选都生效，不必逐个建模入口传参。</p>
 *
 * @param sampling       采样参数
 * @param retryAttempts  失败后的重试次数；{@code null} 或 0 表示不额外重试
 * @param retryBackoffMs 首次重试前的等待毫秒，{@code null} 用 {@link #DEFAULT_RETRY_BACKOFF_MS}
 * @author owlzhangfq@gmail.com
 */
public record ModelCallTuning(ModelSampling sampling, Integer retryAttempts, Integer retryBackoffMs) {

    /** 只填了重试次数时的退避起点。 */
    public static final int DEFAULT_RETRY_BACKOFF_MS = 500;

    public boolean retryEnabled() {
        return retryAttempts != null && retryAttempts > 0;
    }

    public int effectiveBackoffMs() {
        return retryBackoffMs == null ? DEFAULT_RETRY_BACKOFF_MS : retryBackoffMs;
    }

    /** 没有任何调整时原样返回，保持未配置智能体的链路不变。 */
    public Model applyTo(Model model) {
        Model tuned = sampling.isEmpty() ? model : new SamplingModel(model, sampling.toGenerateOptions());
        return retryEnabled() ? new ResilientChatModel(tuned, retryAttempts, effectiveBackoffMs()) : tuned;
    }

    /** 以智能体采样参数作默认值；单次调用显式指定的参数（如低温精确模式）仍然优先。 */
    private record SamplingModel(Model delegate, GenerateOptions defaults) implements Model {

        @Override
        public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
            return delegate.stream(messages, tools, GenerateOptions.mergeOptions(options, defaults));
        }

        @Override
        public String getModelName() {
            return delegate.getModelName();
        }

        @Override
        public boolean supportsNativeStructuredOutput() {
            return delegate.supportsNativeStructuredOutput();
        }

        @Override
        public boolean supportsNativeStructuredOutputWithTools() {
            return delegate.supportsNativeStructuredOutputWithTools();
        }

        @Override
        public boolean supportsToolChoiceSpecific() {
            return delegate.supportsToolChoiceSpecific();
        }

        @Override
        public int getContextWindowSize() {
            return delegate.getContextWindowSize();
        }
    }
}
