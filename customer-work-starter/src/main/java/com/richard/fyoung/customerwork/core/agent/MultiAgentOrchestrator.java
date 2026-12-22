package com.richard.fyoung.customerwork.core.agent;

import com.richard.fyoung.customerwork.capability.approval.PendingApprovalService;
import com.richard.fyoung.customerwork.capability.handoff.HandoffService;
import com.richard.fyoung.customerwork.capability.typesafe.JevDecisionService;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.infra.config.properties.MultiAgentProperties;
import com.richard.fyoung.customerwork.core.dto.IntentResult;
import com.richard.fyoung.customerwork.safety.security.AgentInvocationIdentity;
import com.richard.fyoung.customerwork.tool.AfterSalesTools;
import com.richard.fyoung.customerwork.tool.DefaultActiveGroupsToolkit;
import com.richard.fyoung.customerwork.tool.KnowledgeBaseTools;
import com.richard.fyoung.customerwork.tool.ManagedToolkit;
import com.richard.fyoung.customerwork.tool.ToolRegistrar;
import com.richard.fyoung.customerwork.tool.OrderTools;
import com.richard.fyoung.customerwork.tool.backend.AfterSalesBackend;
import com.richard.fyoung.customerwork.tool.backend.KnowledgeBackend;
import com.richard.fyoung.customerwork.tool.backend.OrderBackend;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.Model;
import io.agentscope.core.tool.Toolkit;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import com.richard.fyoung.customerwork.infra.config.properties.MultiAgentProperties;

/**
 * 多 Agent 编排器（对应「多 Agent 与分布式协作」：智能路由 + 并行 / 串行 + reduce 归纳，AgentScope 2.0 迁移版）。
 *
 * <p>1.x 的 {@code Pipelines} 在 2.0 已移除；本类改用 Reactor 直接编排三个专职专家 Agent
 * （订单 / 售后 / 知识库），同一批专家也被 {@code HarnessAgentFactory} 注册为主智能体的 subagent。
 * 一次 {@link #consult} 的 fanout 链路为 <b>路由 → 并行会诊 → 归纳</b>：</p>
 * <ol>
 *   <li><b>智能路由</b>（{@code routingEnabled}）：先用轻量分诊器判断意图，只把问题发给<b>相关</b>专家，
 *       省 token、更准；分诊失败或 other 意图则广播全部，保证不漏；</li>
 *   <li><b>真并行 fanout</b>：每个 {@code agent.call} 经 {@code subscribeOn(boundedElastic)} 挪到独立线程，
 *       即便底层模型调用是阻塞式也能真并发；受 {@code maxConcurrency} 限流，单专家 {@code timeoutSeconds}
 *       超时与异常均被隔离成占位结果，不拖垮整体；</li>
 *   <li><b>reduce 归纳</b>（{@code reduceEnabled}）：用归纳器把多专家结论二次合成<b>统一口径</b>的简洁回复
 *       （去重、消解冲突），而非简单拼接；单专家或关闭时退化为拼接。</li>
 * </ol>
 *
 * <p><b>sequential（串行）</b>模式则让问题依次流过各专家逐步细化（{@code Mono} 链式）。</p>
 *
 * <p><b>本类是这一轮答复的组织者</b>：分诊器、专家、归纳器都跑在派生会话（{@code <会话>#mas-<阶段>}）上，
 * 它们转不出来或答复被安全闸门拦下时只上报（{@link ConversationTurn}）。本类在归纳出最终答复之后统一收尾——
 * 去向说明接在最终答复末尾（归纳器改写不到它），转人工落在用户自己的会话上、只转一次。
 * 分诊器挂的是一个不结算的轮次：它转不出来时会回退为广播全部专家，用户照样拿到完整答复。</p>
 *
 * <p>说明：HarnessAgent 的 subagent 由主智能体在 ReAct 循环里自行逐个 spawn，<b>本质串行且不可编程控制</b>；
 * 需要"主 + 子智能体"<b>可控并行</b>时走本编排器，跨进程则用 A2A + Nacos 注册发现。</p>
 */
@Component
public class MultiAgentOrchestrator {

    private static final Logger log = LoggerFactory.getLogger(MultiAgentOrchestrator.class);

    /** 编排模式常量（避免魔法值）。 */
    /**
     * 多 Agent 协作关闭时的答复。
     *
     * <p>返回一句可读的话而不是空串或异常：这个入口对调用方（后台工作台）是一个正常接口，
     * 关闭是运维的选择而不是故障。</p>
     */
    static final String DISABLED_REPLY = "多智能体协作当前未启用，请通过常规对话入口咨询。";

    private static final String MODE_SEQUENTIAL = "sequential";
    /** 错误码。 */
    private static final String ERR_EXPERT_FAIL = "MAS-EXPERT-FAIL";
    private static final String ERR_ROUTE_FAIL = "MAS-ROUTE-FAIL";
    private static final String ERR_REDUCE_FAIL = "MAS-REDUCE-FAIL";
    private static final String ERR_HANDOFF_FAIL = "MAS-HANDOFF-FAIL";

    /** 配置里引用了编排器手里没有的工具组时的错误码。 */
    private static final String ERR_UNKNOWN_TOOL_GROUP = "MAS-TOOL-GROUP-UNKNOWN";

    /** 可观测指标名（并行编排健康度，经 Micrometer 暴露到 /actuator/prometheus）。 */
    private static final String M_ROUTE = "customerwork.mas.route";
    private static final String M_FANOUT_EXPERTS = "customerwork.mas.fanout.experts";
    private static final String M_EXPERT = "customerwork.mas.expert";
    private static final String M_REDUCE = "customerwork.mas.reduce";

    private final Model model;
    private final CustomerWorkProperties properties;
    private final OrderBackend orderBackend;
    private final AfterSalesBackend afterSalesBackend;
    private final KnowledgeBackend knowledgeBackend;
    /** 可为 null：未接入 Micrometer 时降级为无指标（仅日志）。 */
    private MeterRegistry meterRegistry;
    private JevDecisionService jevDecisionService;
    /** 可为 null：未装配工单服务时，内部调用上报的转人工只记日志，说明照常追加。 */
    private HandoffService handoffService;

    /** 可为 null：未装配审批服务时退款只登记售后工单。 */
    private PendingApprovalService approvalService;
    /**
     * 治理中间件装配器：与 {@code CustomerServiceAgentFactory} 共用同一份装配。
     *
     * <p>可为 null——仅出现在不经 Spring 的单元测试里（见下方无装配器构造）。
     * 生产链路一律由 Spring 注入，{@code AgentAssemblyAlignmentTest} 会断言这一点。</p>
     */
    private final AgentGovernanceAssembler governanceAssembler;

    /** Spring 注入构造：MeterRegistry 经 ObjectProvider 可选注入（actuator 缺席时降级）。 */
    @Autowired
    public MultiAgentOrchestrator(Model model,
                                  CustomerWorkProperties properties,
                                  OrderBackend orderBackend,
                                  AfterSalesBackend afterSalesBackend,
                                  KnowledgeBackend knowledgeBackend,
                                  AgentGovernanceAssembler governanceAssembler,
                                  ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this(model, properties, orderBackend, afterSalesBackend, knowledgeBackend, governanceAssembler);
        this.meterRegistry = meterRegistryProvider.getIfAvailable();
    }

    /**
     * 无指标 / 无装配器构造（<b>仅单测使用</b>）。
     *
     * <p>装配器为 null 时专家 Agent 不挂治理中间件——这在生产上等于 token 不计配额、
     * 敏感词与工具审批全部失效，因此该构造绝不能出现在生产装配路径上。</p>
     */
    public MultiAgentOrchestrator(Model model,
                                  CustomerWorkProperties properties,
                                  OrderBackend orderBackend,
                                  AfterSalesBackend afterSalesBackend,
                                  KnowledgeBackend knowledgeBackend) {
        this(model, properties, orderBackend, afterSalesBackend, knowledgeBackend, null);
    }

    public MultiAgentOrchestrator(Model model,
                                  CustomerWorkProperties properties,
                                  OrderBackend orderBackend,
                                  AfterSalesBackend afterSalesBackend,
                                  KnowledgeBackend knowledgeBackend,
                                  AgentGovernanceAssembler governanceAssembler) {
        this.model = model;
        this.properties = properties;
        this.orderBackend = orderBackend;
        this.afterSalesBackend = afterSalesBackend;
        this.knowledgeBackend = knowledgeBackend;
        this.governanceAssembler = governanceAssembler;
    }

    /**
     * Jev 决策服务（可选）：仅 {@code customer-work.typesafe.enabled=true} 时才有 Bean。
     * 走 setter 而非构造参数：该类有多个构造重载被单测大量使用，增益型依赖不该连锁改动它们。
     */
    @Autowired(required = false)
    void setJevDecisionService(JevDecisionService jevDecisionService) {
        this.jevDecisionService = jevDecisionService;
    }

    /** 工单服务（可选）：理由同 {@link #setJevDecisionService}，增益型依赖不改构造器。 */
    @Autowired(required = false)
    void setHandoffService(HandoffService handoffService) {
        this.handoffService = handoffService;
    }

    /** 审批服务（可选）：注入后专家登记的退款同样进入人工审批，理由同 {@link #setJevDecisionService}。 */
    @Autowired(required = false)
    void setApprovalService(PendingApprovalService approvalService) {
        this.approvalService = approvalService;
    }

    /** 测试可注入指标注册表（避免暴露 setter 给生产链路误用）。 */
    void setMeterRegistry(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    /**
     * 构造本次编排各阶段的运行时上下文。
     *
     * <p><b>绝不能用静态常量</b>：框架 {@code ReActAgent} 内部按 {@code slotKey(userId, sessionId)}
     * 在实例字段 {@code stateCache} 里缓存 {@code AgentState}（含 {@code memory_messages} 对话历史），
     * 把这两个值写成常量会让<b>所有用户命中同一个槽位、共用一份对话历史</b>。
     * 各阶段用不同后缀是为了让路由/归纳的中间轮次不污染专家会诊的历史。</p>
     */
    private RuntimeContext contextFor(String sessionId, String stage) {
        String scoped = (sessionId == null || sessionId.isBlank() ? "default" : sessionId) + "#mas-" + stage;
        return governanceAssembler != null
            ? governanceAssembler.contextFor("multi-agent-" + stage, scoped,
                AgentInvocationIdentity.CHANNEL_INTERNAL)
            : RuntimeContext.builder().userId("multi-agent").sessionId(scoped).build();
    }

    /** 替本轮干活的调用上下文：会话仍按阶段隔离，轮次指向用户会话，内部调用据此只上报不自行处置。 */
    private RuntimeContext delegatedContext(ConversationTurn turn, String stage) {
        RuntimeContext ctx = contextFor(turn.sessionId(), stage);
        ctx.put(ConversationTurn.class, turn);
        return ctx;
    }

    /**
     * 构建三个专职专家 Agent。
     *
     * <p><b>刻意不缓存实例</b>：框架 Agent 在实例字段里按 slot 累积会话状态，
     * 进程级复用同一批实例会让状态跨会话累积（内存只增不减，且历史串号）。
     * 这里每次新建——纯对象组装、不含 IO，成本远低于一次模型调用。</p>
     */
    public List<ReActAgent> buildSpecialists() {
        return buildSpecialists(null);
    }

    /** 带用户会话构建：售后专家登记退款时，审批单需要关联到真实会话。 */
    public List<ReActAgent> buildSpecialists(String sessionId) {
        return enabledExperts().stream().map(expert -> specialist(expert, sessionId)).collect(Collectors.toList());
    }

    /**
     * 参与编排的专家：按配置顺序（{@code order}）稳定排序，跳过 {@code enabled=false} 的。
     *
     * <p>排序对 sequential 模式是语义的一部分（问题依次流过各专家逐步细化），
     * 对 fanout 只影响事件顺序；两种模式共用同一份顺序，免得同一份配置在两条路径上表现不一致。</p>
     */
    List<MultiAgentProperties.Expert> enabledExperts() {
        List<MultiAgentProperties.Expert> experts =
            new ArrayList<>(properties.getMultiAgent().getExperts());
        experts.removeIf(e -> e == null || !e.isEnabled() || e.getName() == null || e.getName().isBlank());
        experts.sort(Comparator.comparingInt(MultiAgentProperties.Expert::getOrder)
            .thenComparing(MultiAgentProperties.Expert::getName));
        return experts;
    }

    private ReActAgent specialist(MultiAgentProperties.Expert expert, String sessionId) {
        Toolkit toolkit = new DefaultActiveGroupsToolkit();
        for (String group : expert.getToolGroups()) {
            Object tool = toolFor(group, sessionId);
            if (tool == null) {
                // 刻意记 error 而不是静默跳过：「配了不生效」比没有这个配置项更糟，
                // 而这种错配只会表现为「这个专家什么都查不到」，从日志里看不出原因。
                log.error("multi-agent expert references unknown tool group, code={}, expert={}, group={}",
                    ERR_UNKNOWN_TOOL_GROUP, expert.getName(), group);
                continue;
            }
            toolkit.registerTool(tool);
        }
        return buildSpecialistAgent(expert.getName(), expert.getSysPrompt(), toolkit);
    }

    /**
     * 工具组 → 工具实例。
     *
     * <p><b>只认三个组</b>：编排器只注入了订单、售后、知识库三个后端，售前 / 会员 / 投诉 / 转人工
     * 那几个组它手里没有。要支持全部七个组，得把这三个 backend 换成 {@code ToolRegistrar}——
     * 而那会改动它的三个构造器与九处测试调用点，是独立的一件事。</p>
     */
    private Object toolFor(String group, String sessionId) {
        if (ToolRegistrar.GROUP_ORDER.equals(group)) {
            return new OrderTools(orderBackend);
        }
        if (ToolRegistrar.GROUP_AFTER_SALES.equals(group)) {
            // 审批单必须关联真实会话；没有会话时只登记售后工单，由坐席在处理台直接处理
            return new AfterSalesTools(afterSalesBackend, sessionId == null ? null : approvalService, sessionId);
        }
        if (ToolRegistrar.GROUP_KNOWLEDGE.equals(group)) {
            return new KnowledgeBaseTools(knowledgeBackend);
        }
        return null;
    }

    private ReActAgent buildSpecialistAgent(String name, String prompt, Toolkit toolkit) {
        ReActAgent.Builder builder = ReActAgent.builder()
            .name(name)
            .sysPrompt(prompt)
            .model(model)
            .toolkit(toolkit)
            .maxIters(properties.getMultiAgent().getMaxIters());
        // 治理中间件与主链路共用同一份装配：token 计量、敏感词过滤、工具审批、脱敏、审计
        if (governanceAssembler != null) {
            governanceAssembler.applyTo(builder);
        }
        return builder.build();
    }

    /**
     * 多专家协作处理一个问题。
     *
     * @param sessionId 会话标识——决定框架状态槽位，<b>必须按会话传入</b>，不可省略
     * @param userText  用户问题
     * @return 聚合后的回复（fanout 模式经路由 + 并行 + 归纳；sequential 模式取最终结论）
     */
    public Mono<String> consult(String sessionId, String userText) {
        MultiAgentProperties cfg = properties.getMultiAgent();
        // 关掉开关就真的关掉：此前 enabled 在全仓无人读取，置 false 不会关闭任何东西，
        // 而运维看到配置里写着 false 会以为多 Agent 协作已经停用——
        // 一个"配了不生效"的开关比没有开关更危险
        if (!cfg.isEnabled()) {
            log.info("multi-agent orchestration disabled by configuration, sessionId={}", sessionId);
            return Mono.just(DISABLED_REPLY);
        }
        List<ReActAgent> all = buildSpecialists(sessionId);
        Msg msg = userMsg(userText);
        ConversationTurn turn = ConversationTurn.open(sessionId);
        RuntimeContext consultCtx = delegatedContext(turn, "consult");

        if (MODE_SEQUENTIAL.equalsIgnoreCase(cfg.getMode())) {
            log.info("multi-agent orchestration: sequential, {} specialists", all.size());
            return sequential(all, msg, consultCtx).map(Msg::getTextContent)
                .flatMap(reply -> settle(turn, reply))
                .doFinally(signal -> closeAgents(all, "multi-agent-sequential"));
        }
        return selectExperts(sessionId, userText, all)
            .flatMap(experts -> {
                log.info("multi-agent orchestration: parallel fanout, {} experts (routed), maxConcurrency={}, timeout={}s",
                    experts.size(), cfg.getMaxConcurrency(), cfg.getTimeoutSeconds());
                List<Mono<Msg>> tasks = experts.stream()
                    .map(agent -> callExpert(agent, msg, consultCtx))
                    .collect(Collectors.toList());
                return fanout(tasks, cfg.getMaxConcurrency());
            })
            .flatMap(replies -> reduce(turn, userText, replies))
            .flatMap(reply -> settle(turn, reply))
            .doFinally(signal -> closeAgents(all, "multi-agent-fanout"));
    }

    /**
     * 本轮收尾：内部调用上报的去向说明接在最终答复末尾，需要转人工时落到用户会话上、只转一次。
     *
     * <p>放在归纳之后：说明若留在专家的中间结论里，归纳器改写时可以把它改掉或丢掉；
     * 转人工由这里统一做，而不是各专家并行时各建一次——同一会话并发建单可能建出两张。
     * 建单是一次落库，挪到 boundedElastic；失败只记日志，说明照常给用户。</p>
     */
    private Mono<String> settle(ConversationTurn turn, String reply) {
        if (!turn.hasEscalations()) {
            return Mono.just(reply);
        }
        String settled = turn.appendNotices(reply);
        Optional<String> reason = turn.handoffReason();
        if (reason.isEmpty() || handoffService == null) {
            return Mono.just(settled);
        }
        return Mono.fromCallable(() -> handoffService.create(turn.sessionId(), reason.get()))
            .subscribeOn(Schedulers.boundedElastic())
            .thenReturn(settled)
            .onErrorResume(e -> {
                log.error("multi-agent handoff failed, errorCode={}, session={}", ERR_HANDOFF_FAIL,
                    turn.sessionId(), e);
                return Mono.just(settled);
            });
    }

    /**
     * 智能路由：开启时用轻量分诊器判断意图，只挑相关专家；关闭 / 分诊失败时返回全部专家。
     *
     * <p>包级可见，便于单测以关闭路径离线断言退化为全部专家。</p>
     */
    Mono<List<ReActAgent>> selectExperts(String sessionId, String userText, List<ReActAgent> all) {
        MultiAgentProperties cfg = properties.getMultiAgent();
        if (!cfg.isRoutingEnabled()) {
            recordRoute("disabled", all.size());
            return Mono.just(all);
        }
        // 快车道：规则命中唯一意图则直路由，跳过 LLM 分诊（省一次模型调用、提准降延迟）
        if (cfg.isFastRouteEnabled()) {
            Optional<String> fast = fastRouteIntent(userText);
            if (fast.isPresent()) {
                List<ReActAgent> picked = expertsForIntent(fast.get(), all);
                log.info("multi-agent routing(fast-lane): intent={}, picked={}", fast.get(),
                    picked.stream().map(ReActAgent::getName).collect(Collectors.toList()));
                recordRoute("fast:" + fast.get(), picked.size());
                return Mono.just(picked);
            }
        }
        // 中车道：Jev 结构化决策（高置信才采信；不可用/低置信/判 other 一律落到慢车道）
        if (jevDecisionService != null) {
            return jevRoute(userText, all).switchIfEmpty(Mono.defer(() -> llmRoute(sessionId, userText, all)));
        }
        return llmRoute(sessionId, userText, all);
    }

    /**
     * Jev 中车道。返回 empty 表示「没有可采信的决策」，由调用方切到 LLM 分诊。
     *
     * <p>置信度门槛与「other」语义收在 {@code TurnDecision#routableIntent}，与主链路工具收窄共用一套判定。
     * 调用是异步的，不占 Reactor 线程。</p>
     */
    private Mono<List<ReActAgent>> jevRoute(String userText, List<ReActAgent> all) {
        double minConfidence = jevDecisionService.properties().getIntentMinConfidence();
        return jevDecisionService.decideTurn(userText)
            .flatMap(decision -> Mono.justOrEmpty(decision.routableIntent(minConfidence))
                .map(intent -> {
                    List<ReActAgent> picked = expertsForIntent(intent, all);
                    log.info("multi-agent routing(jev-lane): intent={}, confidence={}, picked={}", intent,
                        decision.intent().confidence(),
                        picked.stream().map(ReActAgent::getName).collect(Collectors.toList()));
                    recordRoute("jev:" + intent, picked.size());
                    return picked;
                }))
            .onErrorResume(e -> {
                log.error("multi-agent jev routing failed, fallback to llm, errorCode={}", ERR_ROUTE_FAIL, e);
                return Mono.empty();
            });
    }

    /** 慢车道：交 LLM 分诊。 */
    private Mono<List<ReActAgent>> llmRoute(String sessionId, String userText, List<ReActAgent> all) {
        return Mono.using(
                this::routerAgent,
                // 分诊器的产出只用来挑专家、不交给用户，挂无人收尾的一轮：它转不出来时本就回退为广播全部专家，
                // 不该打扰用户
                router -> router.call("判断用户意图并结构化输出：" + userText, IntentResult.class,
                    delegatedContext(ConversationTurn.unattended(sessionId), "router")),
                router -> AgentResourceCloser.closeQuietly(router, "multi-agent-router"))
            .map(message -> message.getStructuredData(IntentResult.class))
            .map(intent -> {
                if (intent.lessConfidentThan(properties.getMultiAgent().getRouteMinConfidence())) {
                    log.info("multi-agent routing: low confidence, use all experts, intent={}, confidence={}",
                        intent.intent(), intent.confidence());
                    recordRoute("low-confidence", all.size());
                    return all;
                }
                List<ReActAgent> picked = expertsForIntent(intent.intent(), all);
                log.info("multi-agent routing: intent={}, confidence={}, picked={}", intent.intent(), intent.confidence(),
                    picked.stream().map(ReActAgent::getName).collect(Collectors.toList()));
                recordRoute(intent.intent(), picked.size());
                return picked;
            })
            .onErrorResume(err -> {
                log.error("multi-agent routing failed, fallback to all experts, errorCode={}", ERR_ROUTE_FAIL, err);
                recordRoute("fallback", all.size());
                return Mono.just(all);
            });
    }

    /**
     * 意图 → 专家子集的纯映射（可离线确定性单测）：
     * order→订单专家，refund/complaint→售后专家，consult→知识库专家，其余（含 other/未知）→全部专家。
     */
    List<ReActAgent> expertsForIntent(String intent, List<ReActAgent> all) {
        String key = intent == null ? "" : intent.trim().toLowerCase();
        if (key.isEmpty()) {
            return all;
        }
        Set<String> names = enabledExperts().stream()
            .filter(e -> e.getIntents().stream()
                .anyMatch(i -> i != null && i.trim().toLowerCase().equals(key)))
            .map(MultiAgentProperties.Expert::getName)
            .collect(Collectors.toSet());
        if (names.isEmpty()) {
            // 没有专家认领这个意图（含 other / 未知）：广播全部，宁可多问几个也不要答不上来
            return all;
        }
        List<ReActAgent> picked = all.stream()
            .filter(a -> names.contains(a.getName()))
            .collect(Collectors.toList());
        return picked.isEmpty() ? all : picked;
    }

    /**
     * 规则快车道：用关键词表判定意图。仅当命中<b>唯一</b>意图时返回该意图（直路由）；
     * 命中多类（语义可能跨域）或无命中时返回 {@code empty}，交 LLM 慢车道兜底。
     *
     * <p>纯函数，可离线确定性单测，亦供意图评测框架（{@code eval} 包）复用。</p>
     */
    public Optional<String> fastRouteIntent(String userText) {
        if (userText == null || userText.trim().isEmpty()) {
            return Optional.empty();
        }
        String hit = null;
        for (Map.Entry<String, List<String>> e : properties.getMultiAgent().getRouteKeywords().entrySet()) {
            boolean matched = e.getValue().stream().anyMatch(userText::contains);
            if (matched) {
                if (hit != null) {
                    return Optional.empty();   // 命中多类意图，语义模糊 → 交 LLM
                }
                hit = e.getKey();
            }
        }
        return Optional.ofNullable(hit);
    }

    /**
     * 真并行扇出组合子：每个任务经 {@code subscribeOn(boundedElastic)} 在独立线程上并发执行
     * （即便底层是阻塞调用也能真并行），受 {@code concurrency} 限流，按完成先后收集。
     *
     * <p>包级可见，便于单测用可控的阻塞 {@code Mono} 直接验证并发度。</p>
     */
    Mono<List<Msg>> fanout(List<Mono<Msg>> tasks, int concurrency) {
        int limit = Math.max(1, concurrency);
        return Flux.fromIterable(tasks)
            .flatMap(task -> task.subscribeOn(Schedulers.boundedElastic()), limit)
            .collectList();
    }

    /**
     * reduce 归纳：开启且多于一个专家时，用归纳器把各专家结论合成统一口径回复；否则退化为拼接。
     *
     * <p>包级可见，便于单测以关闭 / 单专家路径离线断言退化为拼接。</p>
     */
    Mono<String> reduce(ConversationTurn turn, String userText, List<Msg> replies) {
        String joined = aggregate(replies);
        if (!properties.getMultiAgent().isReduceEnabled() || replies.size() <= 1) {
            recordReduce(false);
            return Mono.just(joined);
        }
        recordReduce(true);
        String prompt = "用户问题：" + userText + "\n\n以下是各专家的结论，请综合成一段面向用户的、统一口径的简洁回复，"
            + "去重并消解冲突，不要罗列专家名：\n\n" + joined;
        return Mono.using(
                this::reducerAgent,
                reducer -> reducer.call(prompt, delegatedContext(turn, "reducer")),
                reducer -> AgentResourceCloser.closeQuietly(reducer, "multi-agent-reducer"))
            .map(Msg::getTextContent)
            .onErrorResume(err -> {
                log.error("multi-agent reduce failed, fallback to aggregated replies, errorCode={}", ERR_REDUCE_FAIL, err);
                return Mono.just(joined);
            });
    }

    /** 单专家调用：加超时与错误隔离，并按 expert/outcome 维度记录耗时指标，失败/超时降级为占位。 */
    private Mono<Msg> callExpert(ReActAgent agent, Msg msg, RuntimeContext ctx) {
        String name = agent.getName();
        AtomicLong start = new AtomicLong();
        return agent.call(List.of(msg), ctx)
            .doOnSubscribe(s -> start.set(System.nanoTime()))
            .timeout(Duration.ofSeconds(properties.getMultiAgent().getTimeoutSeconds()))
            .doOnNext(r -> recordExpert(name, "success", System.nanoTime() - start.get()))
            .onErrorResume(err -> {
                String outcome = err instanceof TimeoutException ? "timeout" : "failure";
                recordExpert(name, outcome, System.nanoTime() - start.get());
                log.error("expert call failed in parallel fanout, errorCode={}, expert={}", ERR_EXPERT_FAIL, name, err);
                return Mono.just(errorPlaceholder(name));
            });
    }

    /** 串行编排：问题依次流过各专家，后一个以前一个的回复为输入逐步细化，取最终结论。 */
    private Mono<Msg> sequential(List<ReActAgent> specialists, Msg input, RuntimeContext ctx) {
        Mono<Msg> chain = Mono.just(input);
        for (ReActAgent agent : specialists) {
            chain = chain.flatMap(prev -> agent.call(List.of(prev), ctx));
        }
        return chain;
    }

    /** 聚合 fanout 各专家回复（reduce 关闭 / 单专家时的回退展现）。 */
    String aggregate(List<Msg> replies) {
        return replies.stream()
            .map(m -> "【" + m.getName() + "】" + m.getTextContent())
            .collect(Collectors.joining("\n\n"));
    }

    /**
     * 轻量分诊器：无业务工具、结构化输出意图，单轮即可。
     *
     * <p>同样要挂治理中间件：它是一次真实的模型调用，token 该计进配额，
     * 用户原文也会进它的上下文（分诊提示词里直接拼了 userText）。</p>
     */
    private ReActAgent routerAgent() {
        ReActAgent.Builder builder = ReActAgent.builder()
            .name("RouterAgent")
            .sysPrompt("你是客服分诊器。判断用户消息意图并归类为：order（订单/物流）、refund（退款/售后）、"
                + "complaint（投诉）、consult（政策咨询）、other。confidence 填 0 到 1 的把握程度，拿不准或同时涉及多类诉求时给低值。"
                + "只输出结构化结果，不要调用工具。")
            .model(model)
            .toolkit(new ManagedToolkit())
            .maxIters(1);
        if (governanceAssembler != null) {
            governanceAssembler.applyTo(builder);
        }
        return builder.build();
    }

    /**
     * 归纳器：无业务工具，把多专家结论合成统一口径回复。
     *
     * <p>治理中间件同样必挂——归纳器产出的就是<b>最终发给用户的那段文本</b>，
     * 出站敏感词过滤与脱敏若不在这里生效，等于整条 fanout 链路的最后一公里没有防护。</p>
     */
    private ReActAgent reducerAgent() {
        ReActAgent.Builder builder = ReActAgent.builder()
            .name("ReducerAgent")
            .sysPrompt("你是客服回复归纳器。把多位专家的结论综合成一段面向用户的、统一口径的简洁中文回复："
                + "去重、消解冲突、保留关键事实与来源，不要罗列专家名，不要调用工具。")
            .model(model)
            .toolkit(new ManagedToolkit())
            .maxIters(1);
        if (governanceAssembler != null) {
            governanceAssembler.applyTo(builder);
        }
        return builder.build();
    }

    private void closeAgents(List<ReActAgent> agents, String owner) {
        agents.forEach(agent -> AgentResourceCloser.closeQuietly(agent, owner));
    }

    /** 记录路由结果：意图分布 + 本次 fanout 实际投递的专家数。 */
    void recordRoute(String intent, int expertCount) {
        if (meterRegistry == null) {
            return;
        }
        meterRegistry.counter(M_ROUTE, "intent", intent == null ? "unknown" : intent).increment();
        meterRegistry.summary(M_FANOUT_EXPERTS).record(expertCount);
    }

    /** 记录单专家调用耗时（按 expert + outcome=success/timeout/failure 维度）。 */
    void recordExpert(String expert, String outcome, long nanos) {
        if (meterRegistry == null) {
            return;
        }
        meterRegistry.timer(M_EXPERT, "expert", expert, "outcome", outcome)
            .record(nanos, TimeUnit.NANOSECONDS);
    }

    /** 记录 reduce 是否触发（triggered=true 表示走了归纳器二次合成）。 */
    void recordReduce(boolean triggered) {
        if (meterRegistry == null) {
            return;
        }
        meterRegistry.counter(M_REDUCE, "triggered", String.valueOf(triggered)).increment();
    }

    private Msg userMsg(String text) {
        return Msg.builder().role(MsgRole.USER).name("user")
            .content(TextBlock.builder().text(text).build()).build();
    }

    /** 专家失败/超时的占位消息（保留专家名，便于聚合时标注哪位专家暂不可用）。 */
    private Msg errorPlaceholder(String expertName) {
        return Msg.builder().role(MsgRole.ASSISTANT).name(expertName)
            .content(TextBlock.builder().text("[暂不可用，请稍后重试或转交人工]").build()).build();
    }
}
