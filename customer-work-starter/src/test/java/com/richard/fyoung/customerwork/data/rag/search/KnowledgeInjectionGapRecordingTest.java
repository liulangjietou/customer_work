package com.richard.fyoung.customerwork.data.rag.search;

import com.richard.fyoung.customerwork.data.calllog.AgentCallSessionType;
import com.richard.fyoung.customerwork.data.calllog.AgentCallMeta;
import com.richard.fyoung.customerwork.data.calllog.AgentReplayCapture;
import com.richard.fyoung.customerwork.safety.security.AgentInvocationIdentity;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.middleware.ReasoningInput;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 知识盲区埋点的<b>中间件路径</b>覆盖测试。
 *
 * <p><b>守的是什么 bug</b>：RAG 有两条互不相通的路径——模型主动调 {@code KnowledgeBaseTools}
 * （工具路径，早有埋点）与本中间件自动注入（后台工作台智能体走这条）。盲区埋点原先只做在
 * 工具路径上，判定依据是 {@code KnowledgeBackend.isMiss} 的文案契约，而中间件路径根本不经过
 * {@code KnowledgeBackend}，于是这半条链路的未命中一条都统计不到，盲区看板长期只反映一半。</p>
 *
 * <p>同时守住一条反向约定：<b>检索故障不算盲区</b>。故障是外部服务的可用性问题，
 * 混进盲区排行会让运营看到一批根本不存在的"用户在问但答不上来的问题"。</p>
 *
 * @author owlzhangfq@gmail.com
 */
class KnowledgeInjectionGapRecordingTest {

    /** 记录被埋点的问题，供断言。 */
    private static final class RecordingGapRecorder implements KnowledgeGapRecorder {
        private final List<String> questions = new ArrayList<>();

        @Override
        public void recordMiss(String sessionId, String question) {
            questions.add(question);
        }
    }

    private ReasoningInput inputWith(String userText) {
        return new ReasoningInput(List.of(Msg.builder().role(MsgRole.USER).name("user")
            .content(TextBlock.builder().text(userText).build()).build()), null, null);
    }

    private Flux<AgentEvent> runOnce(KnowledgeInjectionMiddleware mw, String userText) {
        return mw.onReasoning(null, RuntimeContext.builder().userId("u1").sessionId("s1").build(),
            inputWith(userText), in -> Flux.empty());
    }

    @Test
    @DisplayName("检索正常但无召回 = 记一次盲区")
    void emptyRetrievalRecordsGap() {
        RecordingGapRecorder recorder = new RecordingGapRecorder();
        KnowledgeInjectionMiddleware mw = new KnowledgeInjectionMiddleware(
            (agentCode, query) -> "", "agent-a", recorder);

        runOnce(mw, "你们支持开专票吗").blockLast();

        assertEquals(1, recorder.questions.size(),
            "中间件路径的未命中没有被记录 —— 盲区看板会漏掉后台侧的全部数据");
        assertTrue(recorder.questions.get(0).contains("专票"));
    }

    @Test
    @DisplayName("评测题未命中不计入盲区排行")
    void evaluationMissIsNotCounted() {
        RecordingGapRecorder recorder = new RecordingGapRecorder();
        RuntimeContext context = RuntimeContext.builder().userId("u1").sessionId("eval-1").build();
        context.put(AgentCallMeta.class, new AgentCallMeta(null, "u1", "agent-a", "agent-a",
            AgentCallSessionType.EVALUATION, "你们支持开专票吗"));

        recorder.captureMiss("你们支持开专票吗", context, KnowledgeGapEvidence.Path.INJECTION, "agent-a").run();

        assertTrue(recorder.questions.isEmpty());
    }

    @Test
    @DisplayName("有召回内容时不记盲区")
    void successfulRetrievalRecordsNothing() {
        RecordingGapRecorder recorder = new RecordingGapRecorder();
        KnowledgeInjectionMiddleware mw = new KnowledgeInjectionMiddleware(
            (agentCode, query) -> "支持开具增值税专用发票", "agent-a", recorder);

        runOnce(mw, "你们支持开专票吗").blockLast();

        assertTrue(recorder.questions.isEmpty(), "命中了却记成盲区");
    }

    /** 检索服务挂了不是知识盲区，是可用性问题，两者绝不能混在一张排行榜上。 */
    @Test
    @DisplayName("检索抛异常时不记盲区")
    void retrievalFailureDoesNotRecordGap() {
        RecordingGapRecorder recorder = new RecordingGapRecorder();
        KnowledgeInjectionMiddleware mw = new KnowledgeInjectionMiddleware(
            (agentCode, query) -> {
                throw new IllegalStateException("rag service down");
            }, "agent-a", recorder);

        runOnce(mw, "你们支持开专票吗").blockLast();

        assertTrue(recorder.questions.isEmpty(),
            "检索故障被计成了知识盲区 —— 运营会看到一批并不存在的'答不上来的问题'");
    }

    /** 埋点是旁路，未装配时整条链路必须照常工作。 */
    @Test
    @DisplayName("未装配埋点器时不影响主链路")
    void worksWithoutRecorder() {
        KnowledgeInjectionMiddleware mw = new KnowledgeInjectionMiddleware(
            (agentCode, query) -> "", "agent-a");

        runOnce(mw, "随便问问").blockLast();
    }

    @Test
    void explicitOutcomesShouldPreserveInjectionAndRecordOnlyOneCompletedMiss() {
        List<KnowledgeRetrievalResult> outcomes = List.of(
            KnowledgeRetrievalResult.completed(null), KnowledgeRetrievalResult.skipped(),
            KnowledgeRetrievalResult.degraded(null), KnowledgeRetrievalResult.degraded("可用的部分资料"));
        for (KnowledgeRetrievalResult result : outcomes) {
            AtomicInteger retrievals = new AtomicInteger();
            KnowledgeRetrievalProvider provider = new KnowledgeRetrievalProvider() {
                @Override
                public String retrieve(String agentCode, String query) {
                    throw new AssertionError("中间件应读取明确的执行结果");
                }

                @Override
                public KnowledgeRetrievalResult retrieveResult(String agentCode, String query,
                                                               AgentInvocationIdentity identity) {
                    retrievals.incrementAndGet();
                    return result;
                }
            };
            RecordingGapRecorder recorder = new RecordingGapRecorder();
            KnowledgeInjectionMiddleware middleware = new KnowledgeInjectionMiddleware(provider, "agent-a", recorder);
            RuntimeContext context = RuntimeContext.builder().userId("u1").sessionId("s1").build();
            AgentReplayCapture capture = new AgentReplayCapture();
            AgentReplayCapture.bind(context, capture);
            KnowledgeRetrievalCapture knowledgeCapture = new KnowledgeRetrievalCapture();
            KnowledgeRetrievalCapture.bind(context, knowledgeCapture);
            ReasoningInput input = inputWith("如何申请退款");
            for (int i = 0; i < 2; i++) {
                middleware.onReasoning(null, context, input, injected -> {
                    int expectedMessages = result.block() == null ? 1 : 2;
                    assertEquals(expectedMessages, injected.messages().size(), result.status().name());
                    if (result.block() != null) {
                        assertTrue(injected.messages().get(1).getTextContent().contains(result.block()));
                    }
                    return Flux.empty();
                }).blockLast(Duration.ofSeconds(5));
            }
            assertEquals(1, retrievals.get(), "同一轮的再次推理应复用已取得的内容");
            assertEquals(1, knowledgeCapture.snapshot().size());
            assertEquals(result.status(), knowledgeCapture.snapshot().get(0).status());
            assertEquals(result.status() == KnowledgeRetrievalResult.Status.MISS ? 1 : 0,
                recorder.questions.size(), result.status().name());
            if (result.status() == KnowledgeRetrievalResult.Status.SKIPPED) {
                assertTrue(capture.snapshot().ragRetrievals().isEmpty(), "没有执行检索就没有检索回放事实");
            } else {
                assertEquals(1, capture.snapshot().ragRetrievals().size());
                assertEquals(result.status() == KnowledgeRetrievalResult.Status.MISS ? "MISS" : "ERROR",
                    capture.snapshot().ragRetrievals().get(0).status());
            }
        }
    }
}
