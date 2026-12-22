package com.richard.fyoung.customeradmin.openapi.controller;

import com.richard.fyoung.customeradmin.aiconfig.channel.RuntimePublishProperties;
import com.richard.fyoung.customeradmin.aiconfig.channel.publish.RuntimePublishStatus;
import com.richard.fyoung.customeradmin.aiconfig.channel.publish.service.RuntimePublishTaskService;
import com.richard.fyoung.customeradmin.common.exception.GlobalExceptionHandler;
import com.richard.fyoung.customeradmin.openapi.OpenApiWebConfig;
import com.richard.fyoung.customeradmin.openapi.RuntimeConfigAckAuthInterceptor;
import com.richard.fyoung.customerwork.core.constant.OpenApiProtocol;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * ACK 入口的 HTTP 状态契约：客服端 Outbox 只凭状态码决定「已送达」还是「稍后重试」，
 * 没有落库的回执绝不能返回 2xx，否则回执永久丢失、发布任务一直停在未确认。
 */
class RuntimeConfigAckControllerTest {

    private final RuntimePublishTaskService taskService = mock(RuntimePublishTaskService.class);

    @Test
    void persistedAck_shouldReturnSuccessStatus() throws Exception {
        when(taskService.recordAck(any(), eq("pod-1"))).thenReturn(RuntimePublishStatus.APPLIED);
        acknowledge().andExpect(status().isOk());
    }

    @Test
    void storageFailure_shouldReturnServerErrorSoThatClientRetries() throws Exception {
        when(taskService.recordAck(any(), any())).thenThrow(new IllegalStateException("db down"));
        acknowledge().andExpect(status().is5xxServerError());
    }

    @Test
    void rejectedAck_shouldReturnClientError() throws Exception {
        when(taskService.recordAck(any(), any()))
            .thenThrow(new IllegalArgumentException("runtime config content hash mismatch"));
        acknowledge().andExpect(status().is4xxClientError());
    }

    private ResultActions acknowledge() throws Exception {
        RuntimePublishProperties properties = new RuntimePublishProperties();
        properties.setAckIdentities(List.of("tenant-a|pod-1|token-1"));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new RuntimeConfigAckController(taskService))
            .setControllerAdvice(new GlobalExceptionHandler())
            .addInterceptors(new RuntimeConfigAckAuthInterceptor(properties)).build();
        return mvc.perform(post(OpenApiWebConfig.RUNTIME_CONFIG_ACK_PATH)
            .contentType(MediaType.APPLICATION_JSON)
            .header(OpenApiProtocol.RUNTIME_CONFIG_ACK_TOKEN_HEADER, "token-1")
            .content("{\"revision\":\"r\",\"contentHash\":\"h\",\"instanceId\":\"pod-1\","
                + "\"status\":\"APPLIED\",\"appliedAtMs\":1}"));
    }
}
