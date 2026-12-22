package com.richard.fyoung.customerwork.core.service;

import com.richard.fyoung.customerwork.core.agent.AgentGovernanceAssembler;
import com.richard.fyoung.customerwork.core.agent.CustomerServiceAgentFactory;
import com.richard.fyoung.customerwork.core.agent.HarnessAgentFactory;
import com.richard.fyoung.customerwork.core.agent.MultiAgentOrchestrator;
import com.richard.fyoung.customerwork.core.memory.ContextMemoryFactory;
import com.richard.fyoung.customerwork.core.memory.HarnessMemorySyncService;
import com.richard.fyoung.customerwork.core.memory.InMemoryHarnessMemoryStore;
import com.richard.fyoung.customerwork.core.memory.MemoryConsentService;
import com.richard.fyoung.customerwork.core.memory.MemorySubjectResolver;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.infra.config.PermissionConfig;
import com.richard.fyoung.customerwork.core.support.TenantResolver;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.ConfirmResult;
import io.agentscope.core.event.RequireUserConfirmEvent;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import io.agentscope.core.tool.Toolkit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.ObjectProvider;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 会话停在「等待人工确认」之后还能不能继续聊——用真实 Agent、真实会话状态跑多轮。
 *
 * <p>线上曾把退款、转人工配成 ASK，而用户端没有任何回填确认的入口：第一轮工具不执行、用户看到空答复，
 * 之后每一轮都直接报错走兜底。单看第一轮照不出来，必须连着跑。</p>
 *
 * @author owlzhangfq@gmail.com
 */
class PendingConfirmationReleaseTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(20);
    private static final String SESSION = "u1:conv-pending-confirm";
    private static final String TOOL_NAME = "transferToHuman";
    private static final String TRANSFER = "帮我转人工";
    private static final String QUESTION = "运费怎么算";
    private static final String ANSWER = "满 99 包邮。";
    private static final String TRANSFERRED = "已为您转接。";

    private final AtomicInteger transfers = new AtomicInteger();
    private final InMemoryAgentStateStore stateStore = new InMemoryAgentStateStore();

    @TempDir
    Path workspace;

    private final List<CustomerServiceService> services = new ArrayList<>();

    /** Harness 智能体的后台任务会继续写工作区，不释放就会撞上临时目录清理。 */
    @AfterEach
    void releaseAgents() {
        services.forEach(CustomerServiceService::flushHotAgents);
    }

    /** 离线工具：只数真实执行了几次。 */
    public class TransferTools {
        @Tool(description = "转接人工客服")
        public Mono<String> transferToHuman(@ToolParam(name = "reason", description = "原因") String reason) {
            transfers.incrementAndGet();
            return Mono.just("ok");
        }
    }

    @ParameterizedTest(name = "harness={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("用户没确认就接着提问：照常作答，挂起的操作不会被偷偷执行")
    void unconfirmedCall_shouldNotBlockFollowingTurns(boolean harness) {
        CustomerServiceService asking = service(harness, List.of(TOOL_NAME));
        ask(asking, TRANSFER);
        assertEquals(0, transfers.get(), "ASK 命中后工具不应执行");

        assertEquals(ANSWER, ask(asking, QUESTION));
        assertEquals(ANSWER, ask(asking, QUESTION), "释放只发生一次，后续轮次应完全正常");
        assertEquals(0, transfers.get(), "没有确认就等于没有同意，不得替用户放行");
    }

    @ParameterizedTest(name = "harness={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("存量会话：去掉 ASK 配置后，早先卡住的会话能重新转人工")
    void stuckSession_shouldRecoverAfterAskRuleRemoved(boolean harness) {
        ask(service(harness, List.of(TOOL_NAME)), TRANSFER);

        assertEquals(TRANSFERRED, ask(service(harness, List.of()), TRANSFER));
        assertEquals(1, transfers.get(), "重新发起后应真实执行一次");
    }

    @Test
    @DisplayName("非流式入口同样恢复")
    void blockingEntry_shouldRecover() {
        CustomerServiceService asking = service(true, List.of(TOOL_NAME));
        asking.chat(SESSION, TRANSFER).block(TIMEOUT);

        assertEquals(ANSWER, asking.chat(SESSION, QUESTION).block(TIMEOUT));
    }

    @Test
    @DisplayName("带着确认结果进来的调用不受影响：同意后工具照常执行")
    void explicitConfirmation_shouldStillExecuteTool() {
        CustomerWorkProperties properties = properties(List.of(TOOL_NAME));
        PermissionContextState permission = new PermissionConfig().permissionContextState(properties);
        RuntimeContext ctx = context(SESSION);
        ReActAgent agent = agent(properties, permission);
        ToolUseBlock pending = agent.streamEvents(List.of(user(TRANSFER)), ctx)
            .ofType(RequireUserConfirmEvent.class).blockFirst(TIMEOUT).getToolCalls().get(0);

        Msg confirmation = Msg.builder().name("user").role(MsgRole.USER)
            .content(TextBlock.builder().text("同意").build())
            .metadata(Map.of(Msg.METADATA_CONFIRM_RESULTS, List.of(new ConfirmResult(true, pending))))
            .build();
        String reply = agent(properties, permission).streamEvents(List.of(confirmation), context(SESSION))
            .ofType(AgentResultEvent.class).blockLast(TIMEOUT).getResult().getTextContent();

        assertEquals(1, transfers.get());
        assertEquals(TRANSFERRED, reply);
    }

    // ---------- 辅助 ----------

    private static String ask(CustomerServiceService service, String text) {
        return String.join("", service.chatStream(SESSION, text).collectList().block(TIMEOUT));
    }

    private CustomerWorkProperties properties(List<String> askTools) {
        CustomerWorkProperties properties = new CustomerWorkProperties();
        properties.getHarness().setWorkspaceDir(workspace.toString());
        properties.getHarness().getPermission().setEnabled(true);
        properties.getHarness().getPermission().setAskTools(askTools);
        return properties;
    }

    private CustomerServiceService service(boolean harness, List<String> askTools) {
        CustomerWorkProperties properties = properties(askTools);
        properties.getHarness().setEnabled(harness);
        PermissionContextState permission = new PermissionConfig().permissionContextState(properties);
        CustomerServiceAgentFactory factory = mock(CustomerServiceAgentFactory.class);
        when(factory.createAgent(anyString())).thenAnswer(inv -> agent(properties, permission));
        when(factory.contextFor(anyString())).thenAnswer(inv -> context(inv.getArgument(0)));
        Model model = scriptedModel();
        HarnessAgentFactory harnessFactory = new HarnessAgentFactory(factory,
            new ContextMemoryFactory(properties, model), mock(MultiAgentOrchestrator.class), stateStore, permission,
            model, properties, new HarnessMemorySyncService(new InMemoryHarnessMemoryStore(), properties),
            mock(MemoryConsentService.class));
        CustomerServiceService service = new CustomerServiceService(factory, harnessFactory,
            mock(SessionStateManager.class), properties, new MemorySubjectResolver(),
            empty(), empty(), empty(), empty(), empty(), empty(), empty());
        services.add(service);
        return service;
    }

    private ReActAgent agent(CustomerWorkProperties properties, PermissionContextState permission) {
        Toolkit toolkit = new Toolkit();
        toolkit.registerTool(new TransferTools());
        ReActAgent.Builder builder = ReActAgent.builder()
            .name("customer-service")
            .sysPrompt("你是电商客服助手。")
            .model(scriptedModel())
            .toolkit(toolkit)
            .stateStore(stateStore)
            .enablePendingToolRecovery(properties.getInterrupt().isPendingToolRecoveryEnabled())
            .permissionContext(permission);
        // 走真实装配器：恢复能力必须挂在所有建 Agent 的路径上，而不是只在本测试里成立
        new AgentGovernanceAssembler(properties, mock(TenantResolver.class), empty(), empty()).applyTo(builder);
        return builder.build();
    }

    private static RuntimeContext context(String sessionId) {
        return RuntimeContext.builder().userId("u1").sessionId(sessionId).build();
    }

    private static Msg user(String text) {
        return Msg.builder().name("user").role(MsgRole.USER)
            .content(TextBlock.builder().text(text).build()).build();
    }

    /** 最后一条是「转人工」时调工具，是工具结果时宣告已转接，其余一律直接作答。 */
    private static Model scriptedModel() {
        return new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                Msg last = messages.get(messages.size() - 1);
                if (last.getRole() == MsgRole.TOOL) {
                    return Flux.just(response(TextBlock.builder().text(TRANSFERRED).build(), "stop"));
                }
                if (TRANSFER.equals(last.getTextContent())) {
                    return Flux.just(response(ToolUseBlock.builder().id(UUID.randomUUID().toString()).name(TOOL_NAME)
                        .input(Map.of("reason", TRANSFER)).content("{\"reason\":\"" + TRANSFER + "\"}").build(),
                        "tool_calls"));
                }
                return Flux.just(response(TextBlock.builder().text(ANSWER).build(), "stop"));
            }

            @Override
            public String getModelName() {
                return "stub-transfer-model";
            }
        };
    }

    private static ChatResponse response(ContentBlock block, String finishReason) {
        return ChatResponse.builder().id(UUID.randomUUID().toString()).content(List.of(block))
            .usage(new ChatUsage(1, 1, 0.0)).finishReason(finishReason).build();
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> empty() {
        ObjectProvider<T> provider = mock(ObjectProvider.class);
        when(provider.orderedStream()).thenAnswer(inv -> Stream.empty());
        return provider;
    }
}
