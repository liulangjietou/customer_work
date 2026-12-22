package com.richard.fyoung.customeradmin.aiconfig.agent.dto;

import com.richard.fyoung.customerwork.infra.config.ModelCallTuning;
import com.richard.fyoung.customerwork.infra.config.ModelSampling;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/**
 * 智能体新建/编辑请求。{@code mcpIds}/{@code skillIds}/{@code systemToolIds}/{@code subAgentIds}/
 * {@code knowledgeBaseIds} 可选多选；{@code modelId}（主模型）必填；{@code backupModelIds} 为有序备用模型列表
 * （可空=无备模型），运行时主模型失败按序切换。
 * 高级参数全部选填，null 表示使用框架/工厂默认值或部署配置（取值范围校验见 AgentService#validateConfiguration）。
 *
 * <p>{@code knowledgeBaseIds} 追加在末尾而非与其它 {@code xxxIds} 并列：记录组件顺序即位置构造器签名，
 * 插在中间会让所有既有位置构造调用点静默错位（类型恰好相同的相邻参数不会编译报错），追加则安全。</p>
 * @author owlzhangfq@gmail.com
 */
public record AgentSaveRequest(
    @NotBlank(message = "agentName 不能为空") String agentName,
    @NotBlank(message = "agentCode 不能为空") String agentCode,
    @NotNull(message = "modelId 不能为空") Long modelId,
    List<Long> backupModelIds,
    List<Long> mcpIds,
    List<Long> skillIds,
    List<Long> systemToolIds,
    String systemPrompt,
    List<String> capabilities,
    String icon,
    Integer status,
    List<Long> subAgentIds,
    Integer maxIters,
    Integer toolTimeoutSeconds,
    Integer toolMaxAttempts,
    Integer compressTriggerMsgs,
    Integer compressKeepMsgs,
    /** 绑定的 RAG 知识库 ID 列表（可空=不做知识库检索），只允许绑定启用且连通性测试成功的知识库。 */
    List<Long> knowledgeBaseIds,
    /** 可选的 ACTIVE 模型路由策略；为空时继续使用 modelId + backupModelIds。 */
    Long modelRoutePolicyId,
    Double temperature,
    Integer maxTokens,
    Double topP,
    /** 模型调用失败后的重试次数，0 表示显式关闭。 */
    Integer modelRetryAttempts,
    Integer modelRetryBackoffMs) {

    /** 草稿试用按未保存的配置运行，换算口径与正式智能体一致。 */
    public ModelCallTuning modelCallTuning() {
        return new ModelCallTuning(new ModelSampling(temperature, maxTokens, topP),
            modelRetryAttempts, modelRetryBackoffMs);
    }

    /** 保留旧位置构造契约，避免无路由策略与模型调参的既有调用方被迫传占位参数。 */
    public AgentSaveRequest(String agentName,
                            String agentCode,
                            Long modelId,
                            List<Long> backupModelIds,
                            List<Long> mcpIds,
                            List<Long> skillIds,
                            List<Long> systemToolIds,
                            String systemPrompt,
                            List<String> capabilities,
                            String icon,
                            Integer status,
                            List<Long> subAgentIds,
                            Integer maxIters,
                            Integer toolTimeoutSeconds,
                            Integer toolMaxAttempts,
                            Integer compressTriggerMsgs,
                            Integer compressKeepMsgs,
                            List<Long> knowledgeBaseIds) {
        this(agentName, agentCode, modelId, backupModelIds, mcpIds, skillIds, systemToolIds,
            systemPrompt, capabilities, icon, status, subAgentIds, maxIters, toolTimeoutSeconds,
            toolMaxAttempts, compressTriggerMsgs, compressKeepMsgs, knowledgeBaseIds, null,
            null, null, null, null, null);
    }
}
