package com.richard.fyoung.customerwork.core.service;

import com.richard.fyoung.customerwork.core.agent.CustomerServiceAgentFactory;
import com.richard.fyoung.customerwork.core.agent.HarnessAgentFactory;
import com.richard.fyoung.customerwork.core.memory.MemorySubjectKey;
import com.richard.fyoung.customerwork.core.memory.MemorySubjectResolver;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.harness.agent.HarnessAgent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.InOrder;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@code CustomerServiceService#resolveAgent} 按 {@code harness.enabled} 在
 * {@link ReActAgent}（轻量主链路）与 {@link HarnessAgent}（长会话压缩保护）之间路由。
 *
 * <p>开关默认已改为开启（客服主链路借此获得 Compaction 长会话保护），本测试同时覆盖
 * 运维显式关闭时的回退路径——那条路径不需要重新发版即可切回轻量 ReActAgent。</p>
 * @author owlzhangfq@gmail.com
 */
class CustomerServiceHarnessRoutingTest {

    private CustomerServiceAgentFactory agentFactory;
    private HarnessAgentFactory harnessAgentFactory;
    private SessionStateManager sessionStateManager;

    @BeforeEach
    void setUp() {
        agentFactory = mock(CustomerServiceAgentFactory.class);
        harnessAgentFactory = mock(HarnessAgentFactory.class);
        sessionStateManager = mock(SessionStateManager.class);
        when(agentFactory.contextFor(anyString())).thenAnswer(inv ->
            RuntimeContext.builder().userId("tenant").sessionId(inv.getArgument(0)).build());
    }

    private CustomerServiceService buildService(boolean harnessEnabled) {
        CustomerWorkProperties props = new CustomerWorkProperties();
        props.getHarness().setEnabled(harnessEnabled);
        return new CustomerServiceService(agentFactory, harnessAgentFactory, sessionStateManager, props,
            new MemorySubjectResolver(), empty(), empty(), empty(), empty(), empty(), empty(), empty());
    }

    @Test
    void resolveAgent_shouldUseHarnessAgent_whenHarnessEnabled() {
        ReActAgent inner = mock(ReActAgent.class);
        when(agentFactory.createAgent(anyString())).thenReturn(inner);
        HarnessAgent harnessAgent = mock(HarnessAgent.class);
        when(harnessAgentFactory.createHarnessAgent(anyString(), any())).thenReturn(harnessAgent);
        when(harnessAgent.streamEvents(anyList(), any(RuntimeContext.class)))
            .thenReturn(Flux.just(new TextBlockDeltaEvent("r1", "b1", "你好")));
        when(harnessAgentFactory.matchesMemoryConsent(any(), any())).thenReturn(true);

        CustomerServiceService service = buildService(true);

        StepVerifier.create(service.chatStream("s1", "你好"))
            .expectNext("你好")
            .verifyComplete();

        verify(harnessAgentFactory).createHarnessAgent(eq("s1"), any());
        verify(agentFactory, never()).createAgent(anyString());
    }

    /** 分层记忆的读写都靠这条链路触发：不接上的话，记忆只留在实例本地磁盘，重建即丢。 */
    @Test
    void layeredMemory_shouldSyncBeforeTurnAndAfterRelease_forTheSameSubject() {
        HarnessAgent harnessAgent = harnessAgent();
        when(harnessAgentFactory.matchesMemoryConsent(any(), any())).thenReturn(true);
        CustomerServiceService service = buildService(true);

        StepVerifier.create(service.chatStream("s1", "你好")).expectNext("你好").verifyComplete();

        MemorySubjectKey subject = new MemorySubjectResolver()
            .resolve("s1", MemorySubjectResolver.CUSTOMER_SERVICE_AGENT);
        InOrder turn = inOrder(harnessAgentFactory, harnessAgent);
        turn.verify(harnessAgentFactory).createHarnessAgent("s1", subject);
        turn.verify(harnessAgentFactory).syncMemory(subject);
        turn.verify(harnessAgent).streamEvents(anyList(), any(RuntimeContext.class));

        service.discardSession("s1");

        turn.verify(harnessAgent).close();
        turn.verify(harnessAgentFactory).syncMemory(subject);
    }

    @Test
    void cachedAgent_shouldBeRebuilt_whenMemoryConsentChanged() {
        HarnessAgent harnessAgent = harnessAgent();
        CustomerServiceService service = buildService(true);
        when(harnessAgentFactory.matchesMemoryConsent(any(), any())).thenReturn(true, false);

        for (int turn = 0; turn < 3; turn++) {
            StepVerifier.create(service.chatStream("s1", "你好")).expectNext("你好").verifyComplete();
        }

        verify(harnessAgentFactory, times(2)).createHarnessAgent(eq("s1"), any());
        verify(harnessAgent).close();
    }

    private HarnessAgent harnessAgent() {
        HarnessAgent harnessAgent = mock(HarnessAgent.class);
        when(harnessAgentFactory.createHarnessAgent(anyString(), any())).thenReturn(harnessAgent);
        when(harnessAgent.streamEvents(anyList(), any(RuntimeContext.class)))
            .thenReturn(Flux.just(new TextBlockDeltaEvent("r1", "b1", "你好")));
        return harnessAgent;
    }

    @Test
    void resolveAgent_shouldFallBackToReActAgent_whenHarnessDisabled() {
        ReActAgent agent = mock(ReActAgent.class);
        when(agentFactory.createAgent(anyString())).thenReturn(agent);
        when(agent.streamEvents(anyList(), any(RuntimeContext.class)))
            .thenReturn(Flux.just(new TextBlockDeltaEvent("r1", "b1", "你好")));

        CustomerServiceService service = buildService(false);

        StepVerifier.create(service.chatStream("s2", "你好"))
            .expectNext("你好")
            .verifyComplete();

        verify(agentFactory).createAgent("s2");
        verify(harnessAgentFactory, never()).createHarnessAgent(anyString(), any());
    }

    @SuppressWarnings("unchecked")
    private <T> ObjectProvider<T> empty() {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(null);
        return provider;
    }
}
