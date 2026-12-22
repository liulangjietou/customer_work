package com.richard.fyoung.customerwork.core.memory;

import com.richard.fyoung.customerwork.core.agent.CustomerServiceAgentFactory;
import com.richard.fyoung.customerwork.core.agent.HarnessAgentFactory;
import com.richard.fyoung.customerwork.core.agent.MultiAgentOrchestrator;
import com.richard.fyoung.customerwork.core.constant.AgentFileNames;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.model.Model;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionMode;
import io.agentscope.core.state.InMemoryAgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import io.agentscope.harness.agent.IsolationScope;
import io.agentscope.harness.agent.filesystem.spec.LocalFilesystemSpec;
import io.agentscope.harness.agent.workspace.WorkspaceManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Harness 分层记忆工作副本位置的契约：同步服务读写的文件必须就是框架为调用方读写的那个文件。
 *
 * <p>框架按隔离范围把 MEMORY.md 放在 {@code {workspace}/{namespace}/} 下：2.0.4 起写入如此，
 * 2.0.5 起读取也不再回落 workspace 根。同步服务此前自己拼 {@code workspace/MEMORY.md}，
 * 于是升级 2.0.5 后水合的记忆框架读不到（读到空串），而框架沉淀的记忆从 2.0.4 起就没回写过——
 * 两头都不报错。原有单测只在同步服务与磁盘之间往返，从不经过真实的 WorkspaceManager，照不出来。
 * 这里一律用真实构建的 HarnessAgent 断言。</p>
 * @author owlzhangfq@gmail.com
 */
class HarnessMemoryFilesContractTest {

    private static final String USER_ID = "tenantA";
    private static final String SESSION_ID = "tenantA:conv-1";

    @TempDir
    Path workspace;

    @TempDir
    Path otherMachine;

    @Test
    void frameworkWrites_arePersisted_andRestoredOnAnotherMachine_withoutSandbox() throws Exception {
        assertRoundTrip("none");
    }

    @Test
    void frameworkWrites_arePersisted_andRestoredOnAnotherMachine_withLocalSandbox() throws Exception {
        assertRoundTrip("local");
    }

    @Test
    void locatorWithoutInstance_matchesInstanceResolution_forBuilderDefaultIsolation() {
        HarnessAgent agent = HarnessAgent.Builder.fromAgent(innerAgent())
            .stateStore(new InMemoryAgentStateStore())
            .workspace(workspace)
            .build();
        try {
            RuntimeContext rc = callerContext();
            assertEquals(HarnessMemoryFiles.memoryFile(agent, rc),
                HarnessMemoryFiles.memoryFile(workspace, HarnessMemoryFiles.BUILDER_DEFAULT_ISOLATION, rc),
                "未挂 filesystem 时框架的默认隔离范围变了：同步更新 BUILDER_DEFAULT_ISOLATION");
            assertEquals(agent.getWorkspaceManager().getMemoryDir(rc),
                HarnessMemoryFiles.memoryDir(workspace, HarnessMemoryFiles.BUILDER_DEFAULT_ISOLATION, rc));
            assertNotEquals(workspace.resolve(AgentFileNames.MEMORY_MD), HarnessMemoryFiles.memoryFile(agent, rc),
                "本用例的前提：带 userId 的调用方，记忆不在 workspace 根下");
        } finally {
            agent.close();
        }
    }

    @Test
    void locatorWithoutInstance_matchesInstanceResolution_forAgentIsolation() {
        HarnessAgent agent = HarnessAgent.Builder.fromAgent(innerAgent())
            .stateStore(new InMemoryAgentStateStore())
            .workspace(workspace)
            .filesystem(new LocalFilesystemSpec().isolationScope(IsolationScope.AGENT))
            .build();
        try {
            RuntimeContext rc = callerContext();
            assertEquals(HarnessMemoryFiles.memoryFile(agent, rc),
                HarnessMemoryFiles.memoryFile(workspace, IsolationScope.AGENT, rc));
        } finally {
            agent.close();
        }
    }

    /**
     * 多租户开启时 userId 就是租户：两个用户的框架调用上下文完全相同，隔离只能靠各自的工作区。
     */
    @Test
    void usersInSameTenant_shouldNotShareMemory() {
        CustomerWorkProperties props = memoryProps("none");
        InMemoryHarnessMemoryStore store = new InMemoryHarnessMemoryStore();
        HarnessAgentFactory factory = factory(props, store);
        HarnessAgent first = factory.createHarnessAgent(SESSION_ID, user("1001"));
        HarnessAgent second = factory.createHarnessAgent(SESSION_ID, user("1002"));
        try {
            first.getWorkspaceManager().writeMemoryFileUtf8(callerContext(), AgentFileNames.MEMORY_MD, "- 1001 的地址");
            factory.syncMemory(user("1001"));
            factory.syncMemory(user("1002"));

            assertEquals("", second.getWorkspaceManager().readMemoryMd(callerContext()));
            assertTrue(store.load(user("1002").scopeId()).isEmpty());
        } finally {
            first.close();
            second.close();
        }
    }

    @Test
    void sharedWorkspaceFiles_shouldStayVisible_inSubjectWorkspace() throws Exception {
        Files.writeString(workspace.resolve("AGENTS.md"), "公共人格设定");
        HarnessAgentFactory factory = factory(memoryProps("none"), new InMemoryHarnessMemoryStore());

        HarnessAgent agent = factory.createHarnessAgent(SESSION_ID, user("1001"));
        try {
            assertEquals("公共人格设定", agent.getWorkspaceManager().readAgentsMd(callerContext()));
        } finally {
            agent.close();
        }
    }

    @Test
    void withoutConsent_agentIsBuiltWithoutMemory_andMismatchIsDetectedAfterGrant() {
        MemoryConsentService consent = mock(MemoryConsentService.class);
        HarnessAgentFactory factory = factory(memoryProps("none"), new InMemoryHarnessMemoryStore(), consent);

        HarnessAgent agent = factory.createHarnessAgent(SESSION_ID, user("1001"));
        try {
            assertTrue(agent.getDelegate().getMiddlewares().stream()
                .noneMatch(middleware -> middleware.getClass().getSimpleName().contains("Memory")));
            assertTrue(factory.matchesMemoryConsent(agent, user("1001")));

            when(consent.isGranted(user("1001"))).thenReturn(true);
            assertFalse(factory.matchesMemoryConsent(agent, user("1001")), "授权后要重建才会开始记忆");
        } finally {
            agent.close();
        }
    }

    private void assertRoundTrip(String sandboxMode) {
        InMemoryHarnessMemoryStore store = new InMemoryHarnessMemoryStore();
        RuntimeContext rc = callerContext();
        HarnessAgentFactory factory = factory(memoryProps(sandboxMode), store);
        HarnessAgent agent = factory.createHarnessAgent(SESSION_ID, user("1001"));
        try {
            agent.getWorkspaceManager().writeMemoryFileUtf8(rc, AgentFileNames.MEMORY_MD, "- 偏好京东快递");
            agent.getWorkspaceManager().appendMemoryFileUtf8(rc, "memory/2026-12-22.md", "- 今天要退耳机");
            assertTrue(factory.matchesMemoryConsent(agent, user("1001")));
            factory.syncMemory(user("1001"));
        } finally {
            agent.close();
        }

        // 换一台机器：工作区是空的，只有权威存储还在
        workspace = otherMachine;
        HarnessAgentFactory rebuilt = factory(memoryProps(sandboxMode), store);
        HarnessAgent next = rebuilt.createHarnessAgent(SESSION_ID, user("1001"));
        try {
            rebuilt.syncMemory(user("1001"));
            WorkspaceManager wm = next.getWorkspaceManager();
            assertEquals("- 偏好京东快递", wm.readMemoryMd(rc).strip(),
                "取回的记忆必须落在框架为该调用方读取的位置（sandbox=" + sandboxMode + "）");
            assertEquals("- 今天要退耳机", wm.readMemoryFileUtf8(rc, "memory/2026-12-22.md").strip(),
                "尚未合并进 MEMORY.md 的按日要点也不能丢（sandbox=" + sandboxMode + "）");
        } finally {
            next.close();
        }
    }

    private CustomerWorkProperties memoryProps(String sandboxMode) {
        CustomerWorkProperties props = new CustomerWorkProperties();
        props.getHarness().setWorkspaceDir(workspace.toString());
        props.getHarness().setMemoryEnabled(true);
        props.getHarness().getSandbox().setMode(sandboxMode);
        return props;
    }

    private static MemorySubjectKey user(String userId) {
        return new MemorySubjectKey("tenantA", MemorySubjectType.USER, userId,
            MemorySubjectResolver.CUSTOMER_SERVICE_AGENT);
    }

    private HarnessAgentFactory factory(CustomerWorkProperties props, HarnessMemoryStore store) {
        MemoryConsentService consent = mock(MemoryConsentService.class);
        when(consent.isGranted(any())).thenReturn(true);
        return factory(props, store, consent);
    }

    private HarnessAgentFactory factory(CustomerWorkProperties props, HarnessMemoryStore store,
                                        MemoryConsentService consent) {
        CustomerServiceAgentFactory agentFactory = mock(CustomerServiceAgentFactory.class);
        when(agentFactory.createAgent(anyString())).thenAnswer(inv -> innerAgent());
        return new HarnessAgentFactory(agentFactory, new ContextMemoryFactory(props, mock(Model.class)),
            mock(MultiAgentOrchestrator.class), new InMemoryAgentStateStore(),
            PermissionContextState.builder().mode(PermissionMode.DEFAULT).build(), mock(Model.class), props,
            new HarnessMemorySyncService(store, props), consent);
    }

    private static ReActAgent innerAgent() {
        return ReActAgent.builder().name("inner-agent").model(mock(Model.class)).toolkit(new Toolkit()).build();
    }

    /** 与客服链路 {@code AgentGovernanceAssembler#contextFor} 同形：userId 为租户解析结果，sessionId 为会话号。 */
    private static RuntimeContext callerContext() {
        return RuntimeContext.builder().userId(USER_ID).sessionId(SESSION_ID).build();
    }
}
