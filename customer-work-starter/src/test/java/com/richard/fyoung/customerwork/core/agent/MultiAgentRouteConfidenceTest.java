package com.richard.fyoung.customerwork.core.agent;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.tool.backend.MockAfterSalesBackend;
import com.richard.fyoung.customerwork.tool.backend.MockKnowledgeBackend;
import com.richard.fyoung.customerwork.tool.backend.MockOrderBackend;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 模型分诊的把握程度：走真实框架的结构化输出解析，只有模型回答是脚本化的。
 *
 * @author owlzhangfq@gmail.com
 */
class MultiAgentRouteConfidenceTest {

    /** 没有任何关键词命中的句子，确保不被快车道截走。 */
    private static final String NEUTRAL = "帮我看看这个";

    @Test
    @DisplayName("把握程度低：问全部专家，不按拿不准的意图只问一个")
    void lowConfidence_shouldAskAllExperts() {
        assertEquals(3, route(",\"confidence\":0.3").size());
    }

    @Test
    @DisplayName("把握程度够：只问相关专家")
    void highConfidence_shouldAskMatchingExpertOnly() {
        List<ReActAgent> picked = route(",\"confidence\":0.9");

        assertEquals(1, picked.size());
        assertEquals("AfterSalesExpert", picked.get(0).getName());
    }

    @Test
    @DisplayName("模型没给把握程度：沿用原有行为采信意图")
    void missingConfidence_shouldKeepTrustingIntent() {
        assertEquals(1, route("").size());
    }

    private List<ReActAgent> route(String confidenceJson) {
        MultiAgentOrchestrator orchestrator = new MultiAgentOrchestrator(routerModel(confidenceJson),
            new CustomerWorkProperties(), new MockOrderBackend(), new MockAfterSalesBackend(),
            new MockKnowledgeBackend());
        return orchestrator.selectExperts("s1", NEUTRAL, orchestrator.buildSpecialists())
            .block(Duration.ofSeconds(20));
    }

    private static Model routerModel(String confidenceJson) {
        String raw = "{\"response\":{\"intent\":\"refund\",\"orderId\":\"\",\"urgent\":false,\"summary\":\"用户咨询\""
            + confidenceJson + "}}";
        return new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                return Flux.just(ChatResponse.builder()
                    .content(List.of(new ToolUseBlock("call-router", "generate_response", parse(raw), raw, null)))
                    .finishReason("tool_calls")
                    .build());
            }

            @Override
            public String getModelName() {
                return "scripted-router-model";
            }
        };
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parse(String json) {
        try {
            return new ObjectMapper().readValue(json, Map.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException(e);
        }
    }
}
