package com.richard.fyoung.customeradmin.aiconfig.model.entity;

import com.baomidou.mybatisplus.annotation.FieldFill;
import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableField;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableLogic;
import com.baomidou.mybatisplus.annotation.TableName;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.time.LocalDateTime;
import java.util.Objects;

/**
 * AI 模型配置。{@code apiKey} 为 AES/GCM 密文，永不通过接口原样返回给前端
 * （{@code @JsonIgnore} 兜底，真正的回显值走 {@code ModelVO} 的脱敏字段）。
 * @author owlzhangfq@gmail.com
 */
@Data
@TableName("ai_model_config")
public class AiModelConfig {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 归属租户；{@code default} 表示系统共享基线配置。
     *
     * <p>本表在 {@code TenantInterceptors.TENANT_IGNORED_TABLES} 忽略清单里，SQL 拦截器<b>不会</b>
     * 自动改写租户条件，因此这一列必须由 {@code ModelConfigService} 显式读写——
     * 那里实现了 {@code docs/多租户架构设计.md} §2.4 承诺的两级可见性。</p>
     */
    private String tenantId;

    /** 模型目录资产 ID；旧 Agent 仍引用本部署的 {@link #id}。 */
    private Long assetId;
    /** 部署独立声明的限制。空值继承资产，避免改动其他部署共用的模型目录。 */
    private Integer contextWindowOverride;
    private Integer maxOutputTokensOverride;
    private String modelName;
    /** 租户内稳定部署编码。 */
    private String deploymentCode;
    /** 兼容旧字段：实际语义是接入协议，而不是模型厂商。 */
    private String provider;
    /** 新协议字段；迁移期与 {@link #provider} 双写。 */
    private String protocolAdapter;
    @JsonIgnore
    private String apiKey;
    /** SecretRef ID；迁移期优先读它，缺失时回退 {@link #apiKey}。 */
    private Long secretRefId;
    private String baseUrl;
    private String region;
    private String environment;
    private Integer endpointRevision;
    private String lifecycleStatus;
    /** 0=存量兼容免认证；1=ACTIVE 前必须通过且持续持有有效认证。 */
    private Integer certificationRequired;
    private String model;
    /** 0否 / 1是。 */
    private Integer isDefault;
    /** 0禁用 / 1启用。 */
    private Integer status;
    /** 0未测试 / 1成功 / 2失败。 */
    private Integer testStatus;
    private LocalDateTime testTime;

    @TableField(fill = FieldFill.INSERT)
    private Long createBy;
    @TableField(fill = FieldFill.INSERT)
    private LocalDateTime createTime;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private Long updateBy;
    @TableField(fill = FieldFill.INSERT_UPDATE)
    private LocalDateTime updateTime;
    @TableLogic
    private Integer deleted;

    /** 展示、运行时和认证共用同一窗口。旧资产中的非正数表示未知。 */
    public Integer effectiveContextWindow(AiModelAsset asset) {
        if (contextWindowOverride != null) {
            return contextWindowOverride;
        }
        Integer window = asset == null ? null : asset.getContextWindow();
        return window != null && window > 0 ? window : null;
    }

    /** 未设部署上限时沿用模型资产的能力声明。 */
    public Integer effectiveMaxOutputTokens(AiModelAsset asset) {
        if (maxOutputTokensOverride != null) {
            return maxOutputTokensOverride;
        }
        return asset == null ? null : asset.getMaxOutputTokens();
    }

    /** 与资产默认值相同时保留继承关系。 */
    public void applyTokenLimits(AiModelAsset asset, Integer window, Integer output) {
        contextWindowOverride = Objects.equals(window, asset.getContextWindow()) ? null : window;
        maxOutputTokensOverride = Objects.equals(output, asset.getMaxOutputTokens()) ? null : output;
    }

    /** 比对验证所依据的配置，忽略并发健康探测写入的测试结果和更新时间。 */
    public boolean sameConfigurationAs(AiModelConfig other) {
        return Objects.equals(id, other.id) && Objects.equals(tenantId, other.tenantId)
            && Objects.equals(secretRefId, other.secretRefId) && Objects.equals(apiKey, other.apiKey)
            && Objects.equals(endpointRevision, other.endpointRevision) && Objects.equals(assetId, other.assetId)
            && Objects.equals(contextWindowOverride, other.contextWindowOverride)
            && Objects.equals(maxOutputTokensOverride, other.maxOutputTokensOverride)
            && Objects.equals(provider, other.provider) && Objects.equals(protocolAdapter, other.protocolAdapter)
            && Objects.equals(baseUrl, other.baseUrl) && Objects.equals(model, other.model)
            && Objects.equals(region, other.region) && Objects.equals(environment, other.environment)
            && Objects.equals(modelName, other.modelName) && Objects.equals(deploymentCode, other.deploymentCode)
            && Objects.equals(isDefault, other.isDefault) && Objects.equals(status, other.status)
            && Objects.equals(lifecycleStatus, other.lifecycleStatus)
            && Objects.equals(certificationRequired, other.certificationRequired);
    }
}
