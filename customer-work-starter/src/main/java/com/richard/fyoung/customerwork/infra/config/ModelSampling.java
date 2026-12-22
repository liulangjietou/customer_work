package com.richard.fyoung.customerwork.infra.config;

import io.agentscope.core.model.GenerateOptions;

/**
 * 控制面显式指定的采样参数；字段为 {@code null} 表示沿用部署配置（yml）或厂商默认。
 *
 * <p>与「当前生效值」刻意分开：评测指纹只应因运营显式改了参数而变化，部署方的 yml 基线不参与，
 * 否则存量发布会因为本就生效着的默认温度被门禁判成新版本。</p>
 *
 * @author owlzhangfq@gmail.com
 */
public record ModelSampling(Double temperature, Integer maxTokens, Double topP) {

    /** 没有任何显式指定。 */
    public static final ModelSampling NONE = new ModelSampling(null, null, null);

    public boolean isEmpty() {
        return temperature == null && maxTokens == null && topP == null;
    }

    GenerateOptions toGenerateOptions() {
        return GenerateOptions.builder().temperature(temperature).maxTokens(maxTokens).topP(topP).build();
    }
}
