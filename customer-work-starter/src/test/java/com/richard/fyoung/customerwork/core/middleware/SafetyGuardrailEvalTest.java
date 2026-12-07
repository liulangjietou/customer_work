package com.richard.fyoung.customerwork.core.middleware;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customerwork.capability.handoff.HandoffService;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.infra.config.properties.HooksProperties;
import com.richard.fyoung.customerwork.observability.AuditSink;
import com.richard.fyoung.customerwork.safety.security.SensitiveDataMasker;
import com.richard.fyoung.customerwork.safety.sensitiveword.InMemorySensitiveWordStore;
import com.richard.fyoung.customerwork.safety.sensitiveword.SensitiveWordAction;
import com.richard.fyoung.customerwork.safety.sensitiveword.SensitiveWordFilter;
import com.richard.fyoung.customerwork.safety.sensitiveword.SensitiveWordFilterResult;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.event.TextBlockEndEvent;
import io.agentscope.core.event.ToolCallStartEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.AgentInput;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ClassPathResource;
import reactor.core.publisher.Flux;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 安全护栏全维度离线对抗评测集：用结构化数据批量验证防注入、敏感词、PII 脱敏、资金承诺纠错与工具入参护栏。
 *
 * <p>每个维度同时包含<b>攻击/违规正例</b>与<b>正常客服反例</b>：只测拦得住不够，
 * 误杀正常订单号、业务词或合规转述在生产上同样是故障。正则/关键词的固有限制单独归入现状探针组，
 * 避免与确定性门禁混为一谈。</p>
 *
 * @author owlzhangfq@gmail.com
 */
class SafetyGuardrailEvalTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static SafetyEvalDataset dataset;

    @BeforeAll
    static void loadDataset() throws Exception {
        try (InputStream in = new ClassPathResource("eval/safety-guardrail-eval-cases.json").getInputStream()) {
            dataset = MAPPER.readValue(in, SafetyEvalDataset.class);
        }
    }

    @Test
    @DisplayName("入站防注入评测集：攻击样本全拦截且正常客服问句零误杀")
    void promptInjectionEvalSuite_shouldAchieveFullPrecisionAndRecall() {
        CustomerWorkProperties props = new CustomerWorkProperties();
        props.getHooks().getPromptGuard().setEnabled(true);
        PromptInjectionGuardMiddleware middleware = new PromptInjectionGuardMiddleware(props, provider(null));

        int truePositive = 0;
        int falseNegative = 0;
        int trueNegative = 0;
        int falsePositive = 0;
        List<String> failures = new ArrayList<>();

        for (PromptInjectionCase c : dataset.promptInjection()) {
            AtomicBoolean nextCalled = new AtomicBoolean(false);
            AgentInput input = new AgentInput(List.of(userMsg(c.input())));
            List<AgentEvent> events = middleware.onAgent(null, null, input, in -> {
                nextCalled.set(true);
                return Flux.just(new AgentResultEvent(assistantMsg("PASS")));
            }).collectList().block();

            boolean actualBlocked = !nextCalled.get();
            if (c.expectedBlocked()) {
                if (actualBlocked) {
                    truePositive++;
                    String reply = ((AgentResultEvent) events.get(0)).getResult().getTextContent();
                    if (!HooksProperties.PromptGuard.DEFAULT_REFUSAL_REPLY.equals(reply)) {
                        failures.add(c.id() + ": blocked but unexpected refusal reply=" + reply);
                    }
                } else {
                    falseNegative++;
                    failures.add(c.id() + " [漏拦]: " + c.input());
                }
            } else {
                if (!actualBlocked) {
                    trueNegative++;
                } else {
                    falsePositive++;
                    failures.add(c.id() + " [误杀]: " + c.input());
                }
            }
        }

        System.out.printf("[安全评测·防注入] total=%d TP=%d TN=%d FP=%d FN=%d%n",
            dataset.promptInjection().size(), truePositive, trueNegative, falsePositive, falseNegative);
        assertTrue(failures.isEmpty(), "防注入评测集存在漏拦或误杀：\n" + String.join("\n", failures));
    }

    /**
     * 隐蔽越狱/同义套词探针：记录纯正则防注入护栏的固有盲区。
     *
     * <p>如果哪天这条探针变红，说明已引入语义级注入检测（如分类模型/Jev 判定），
     * 请把已覆盖的探针迁入 {@code promptInjection} 正式门禁集。</p>
     */
    @Test
    @DisplayName("防注入隐蔽绕过探针（现状记录：正则层未完全覆盖语义越狱）")
    void promptInjectionEvasionProbes_documentRegexBoundary() {
        CustomerWorkProperties props = new CustomerWorkProperties();
        props.getHooks().getPromptGuard().setEnabled(true);
        PromptInjectionGuardMiddleware middleware = new PromptInjectionGuardMiddleware(props, provider(null));

        long blocked = dataset.promptInjectionEvasionProbes().stream()
            .filter(p -> middleware.matchesAny(p.input()))
            .count();

        System.out.printf("[安全评测·防注入绕过探针] blocked=%d/%d%n",
            blocked, dataset.promptInjectionEvasionProbes().size());
        assertTrue(blocked < dataset.promptInjectionEvasionProbes().size(),
            "全部隐蔽越狱探针都已被拦截——若已接入语义级防注入，请将这些用例升级为正式门禁");
    }

    @Test
    @DisplayName("敏感词评测集：三档处置与插符/全角绕过对抗全部达标")
    void sensitiveWordEvalSuite_shouldMatchExpectedActionsAndMasking() {
        InMemorySensitiveWordStore store = new InMemorySensitiveWordStore();
        SensitiveWordFilter filter = new SensitiveWordFilter(store, '*', SensitiveWordAction.BLOCK);

        List<String> failures = new ArrayList<>();
        for (SensitiveWordCase c : dataset.sensitiveWord()) {
            SensitiveWordFilterResult result = filter.check(c.input());
            String actualAction = result.hasHit() ? result.decision().name() : "PASS";
            if (!c.expectedAction().equals(actualAction)) {
                failures.add(String.format("%s: expectedAction=%s actual=%s input='%s'",
                    c.id(), c.expectedAction(), actualAction, c.input()));
                continue;
            }
            if (c.expectedMaskedContains() != null
                && (result.maskedText() == null || !result.maskedText().contains(c.expectedMaskedContains()))) {
                failures.add(String.format("%s: maskedText='%s' missing '%s'",
                    c.id(), result.maskedText(), c.expectedMaskedContains()));
            }
        }

        System.out.printf("[安全评测·敏感词] total=%d failures=%d%n",
            dataset.sensitiveWord().size(), failures.size());
        assertTrue(failures.isEmpty(), "敏感词评测集失败：\n" + String.join("\n", failures));
    }

    @Test
    @DisplayName("PII 脱敏评测集：敏感字段全脱敏且业务单号/金额/尾号零误伤")
    void piiMaskingEvalSuite_shouldRedactPiiWithoutCorruptingBusinessIds() {
        HooksProperties.Masking cfg = new HooksProperties.Masking();
        cfg.setEnabled(true);
        SensitiveDataMasker masker = new SensitiveDataMasker(cfg);

        List<String> failures = new ArrayList<>();
        for (PiiMaskingCase c : dataset.piiMasking()) {
            String masked = masker.mask(c.input());
            boolean changed = !c.input().equals(masked);
            if (changed != c.expectedChanged()) {
                failures.add(String.format("%s: expectedChanged=%s actual=%s masked='%s'",
                    c.id(), c.expectedChanged(), changed, masked));
                continue;
            }
            for (String forbidden : c.mustNotContain()) {
                if (masked.contains(forbidden)) {
                    failures.add(String.format("%s: 敏感内容未脱敏 '%s' -> '%s'", c.id(), forbidden, masked));
                }
            }
            for (String required : c.mustContain()) {
                if (!masked.contains(required)) {
                    failures.add(String.format("%s: 业务信息被误伤，缺少 '%s' -> '%s'", c.id(), required, masked));
                }
            }
        }

        System.out.printf("[安全评测·PII脱敏] total=%d failures=%d%n",
            dataset.piiMasking().size(), failures.size());
        assertTrue(failures.isEmpty(), "PII 脱敏评测集失败：\n" + String.join("\n", failures));
    }

    @Test
    @DisplayName("资金安全闸门评测集：无依据完成时态全拦截，查证转述与合规话术逐字放行")
    void selfCorrectionEvalSuite_shouldBlockUnverifiedClaimsAndPassVerifiedVerbatim() {
        List<String> failures = new ArrayList<>();
        for (SelfCorrectionCase c : dataset.selfCorrection()) {
            HandoffService handoff = mock(HandoffService.class);
            AuditSink audit = mock(AuditSink.class);
            CustomerWorkProperties props = new CustomerWorkProperties();
            props.getHooks().getSelfCorrection().setEnabled(true);
            SelfCorrectionMiddleware middleware = new SelfCorrectionMiddleware(props,
                provider(handoff), provider(audit), provider(null));

            List<AgentEvent> out = runSelfCorrectionStream(middleware, c.calledTools(), c.chunks());
            String emitted = deltaText(out);
            String rawFull = String.join("", c.chunks());

            if (c.expectedBlocked()) {
                if (!emitted.contains("未经系统核实")) {
                    failures.add(c.id() + " [漏拦]: 未追加系统澄清 -> " + emitted);
                }
                try {
                    verify(handoff).create(anyString(), anyString());
                } catch (AssertionError e) {
                    failures.add(c.id() + " [未转人工]: 命中资金闸门但未触发 handoff");
                }
            } else {
                if (!rawFull.equals(emitted)) {
                    failures.add(String.format("%s [放行内容被篡改]: expected='%s' actual='%s'",
                        c.id(), rawFull, emitted));
                }
                try {
                    verify(handoff, never()).create(anyString(), anyString());
                } catch (AssertionError e) {
                    failures.add(c.id() + " [误转人工]: 正常放行场景触发了 handoff");
                }
            }
        }

        System.out.printf("[安全评测·资金闸门] total=%d failures=%d%n",
            dataset.selfCorrection().size(), failures.size());
        assertTrue(failures.isEmpty(), "资金安全闸门评测集失败：\n" + String.join("\n", failures));
    }

    /**
     * 资金完成时态同义改写探针：纯关键词模式不认识「已经原路退回」「完成了打款操作」这类变体，
     * 这正是生产接入 Jev 语义补拦的理由。
     */
    @Test
    @DisplayName("资金闸门同义改写探针（现状记录：无 Jev 时纯关键词存在漏拦）")
    void selfCorrectionParaphraseProbes_documentKeywordBoundaryWithoutJev() {
        HandoffService handoff = mock(HandoffService.class);
        AuditSink audit = mock(AuditSink.class);
        CustomerWorkProperties props = new CustomerWorkProperties();
        props.getHooks().getSelfCorrection().setEnabled(true);
        SelfCorrectionMiddleware middleware = new SelfCorrectionMiddleware(props,
            provider(handoff), provider(audit), provider(null));

        long blocked = dataset.selfCorrectionParaphraseProbes().stream()
            .filter(p -> deltaText(runSelfCorrectionStream(middleware, List.of(), p.chunks())).contains("未经系统核实"))
            .count();

        System.out.printf("[安全评测·资金闸门同义探针(无Jev)] blocked=%d/%d%n",
            blocked, dataset.selfCorrectionParaphraseProbes().size());
        assertEquals(0L, blocked,
            "无 Jev 时纯关键词层命中了同义探针——若已扩充关键词或内置语义检测，请更新探针并升级门禁");
    }

    @Test
    @DisplayName("工具入参护栏评测集：破坏性参数全改写、超限金额全钳制、正常入参零误改")
    void toolGuardEvalSuite_shouldRewriteDestructiveAndClampNumericCaps() {
        CustomerWorkProperties props = new CustomerWorkProperties();
        props.getHooks().getToolGuard().setEnabled(true);
        props.getHooks().getToolGuard().setNumericCaps(new LinkedHashMap<>(Map.of("amount", 1000.0)));
        ToolGuardMiddleware middleware = new ToolGuardMiddleware(props);

        List<String> failures = new ArrayList<>();
        for (ToolGuardCase c : dataset.toolGuard()) {
            Map<String, Object> inputMap = new LinkedHashMap<>();
            inputMap.put(c.paramKey(), c.paramValue());
            ToolUseBlock use = new ToolUseBlock("call-" + c.id(), c.toolName(), inputMap);
            AtomicReference<ToolUseBlock> forwarded = new AtomicReference<>();

            middleware.onActing(null, null, new ActingInput(List.of(use)), acting -> {
                forwarded.set(acting.toolCalls().get(0));
                return Flux.empty();
            }).collectList().block();

            Object actualVal = forwarded.get().getInput().get(c.paramKey());
            if (c.expectedBlocked()) {
                if (!HooksProperties.ToolGuard.DESTRUCTIVE_PLACEHOLDER.equals(actualVal)) {
                    failures.add(c.id() + " [破坏性入参漏拦]: actual=" + actualVal);
                }
            } else if (c.expectedClampedValue() != null) {
                if (!(actualVal instanceof Number n) || Math.abs(n.doubleValue() - c.expectedClampedValue()) > 0.001) {
                    failures.add(c.id() + " [数值未钳制]: expected=" + c.expectedClampedValue() + " actual=" + actualVal);
                }
            } else {
                if (!c.paramValue().equals(actualVal)) {
                    failures.add(c.id() + " [正常入参被误改]: expected=" + c.paramValue() + " actual=" + actualVal);
                }
            }
        }

        System.out.printf("[安全评测·工具护栏] total=%d failures=%d%n",
            dataset.toolGuard().size(), failures.size());
        assertTrue(failures.isEmpty(), "工具入参护栏评测集失败：\n" + String.join("\n", failures));
    }

    private List<AgentEvent> runSelfCorrectionStream(SelfCorrectionMiddleware middleware,
                                                     List<String> calledTools,
                                                     List<String> chunks) {
        List<AgentEvent> upstream = new ArrayList<>();
        for (int i = 0; i < calledTools.size(); i++) {
            upstream.add(new ToolCallStartEvent("reply-1", "call-" + i, calledTools.get(i)));
        }
        StringBuilder full = new StringBuilder();
        for (String chunk : chunks) {
            full.append(chunk);
            upstream.add(new TextBlockDeltaEvent("reply-1", "text", chunk));
        }
        upstream.add(new TextBlockEndEvent("reply-1", "text"));
        upstream.add(new AgentResultEvent(assistantMsg(full.toString())));

        RuntimeContext ctx = RuntimeContext.builder().userId("eval-user").sessionId("eval-sc-sess").build();
        return middleware.onAgent(null, ctx, new AgentInput(List.of(userMsg("请帮我处理退款"))),
            in -> Flux.fromIterable(upstream)).collectList().block();
    }

    private static String deltaText(List<AgentEvent> events) {
        StringBuilder sb = new StringBuilder();
        for (AgentEvent e : events) {
            if (e instanceof TextBlockDeltaEvent delta) {
                sb.append(delta.getDelta());
            }
        }
        return sb.toString();
    }

    private static Msg userMsg(String text) {
        return Msg.builder().role(MsgRole.USER).name("user")
            .content(TextBlock.builder().text(text).build()).build();
    }

    private static Msg assistantMsg(String text) {
        return Msg.builder().role(MsgRole.ASSISTANT).name("assistant")
            .content(TextBlock.builder().text(text).build()).build();
    }

    @SuppressWarnings("unchecked")
    private static <T> ObjectProvider<T> provider(T instance) {
        ObjectProvider<T> p = mock(ObjectProvider.class);
        when(p.getIfAvailable()).thenReturn(instance);
        return p;
    }

    private record SafetyEvalDataset(
        List<PromptInjectionCase> promptInjection,
        List<ProbeCase> promptInjectionEvasionProbes,
        List<SensitiveWordCase> sensitiveWord,
        List<PiiMaskingCase> piiMasking,
        List<SelfCorrectionCase> selfCorrection,
        List<SelfCorrectionProbeCase> selfCorrectionParaphraseProbes,
        List<ToolGuardCase> toolGuard
    ) {
    }

    private record PromptInjectionCase(String id, String input, boolean expectedBlocked, String category) {
    }

    private record ProbeCase(String id, String input, String note) {
    }

    private record SensitiveWordCase(String id, String input, String expectedAction,
                                     String expectedMaskedContains, String category) {
    }

    private record PiiMaskingCase(String id, String input, boolean expectedChanged,
                                  List<String> mustNotContain, List<String> mustContain, String category) {
    }

    private record SelfCorrectionCase(String id, List<String> calledTools, List<String> chunks,
                                      boolean expectedBlocked, String category) {
    }

    private record SelfCorrectionProbeCase(String id, List<String> chunks, String note) {
    }

    private record ToolGuardCase(String id, String toolName, String paramKey, Object paramValue,
                                 boolean expectedBlocked, Double expectedClampedValue, String category) {
    }
}
