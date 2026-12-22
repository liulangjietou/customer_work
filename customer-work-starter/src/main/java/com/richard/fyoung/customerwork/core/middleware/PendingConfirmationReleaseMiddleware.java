package com.richard.fyoung.customerwork.core.middleware;

import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentStartEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.ToolCallState;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.util.MessageUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 释放停在「等待人工确认」的会话。
 *
 * <p><b>要解决的问题</b>：工具命中 Permission 的 ASK 规则后，框架把调用标成 {@code ASKING} 并<b>随会话状态持久化</b>，
 * 之后每一轮都必须带着确认结果进来，否则直接抛 {@link IllegalStateException}。用户没有确认、而是接着说了别的，
 * 这个会话就再也回不来了——改掉 ASK 配置、重启进程都没用，因为卡住的是已经落库的状态。</p>
 *
 * <p><b>口径</b>：没有确认就等于没有同意。给挂起的调用补一条「未执行」的拒绝结果，本轮照常往下走，
 * 绝不替用户放行。带着确认结果进来的调用（如 AG-UI 的审批恢复）不受影响。</p>
 *
 * <p><b>为什么等框架报错之后再处理，而不是每轮先查一遍</b>：先查要多读一次会话状态，而正常会话永远用不上。
 * 报错之后以状态里是否真有 {@code ASKING} 调用为准，不去匹配异常文案。</p>
 *
 * @author owlzhangfq@gmail.com
 */
public class PendingConfirmationReleaseMiddleware implements MiddlewareBase {

    private static final Logger log = LoggerFactory.getLogger(PendingConfirmationReleaseMiddleware.class);

    /** 写给模型看的工具结果：说清没有执行，避免它向用户声称已经办好。 */
    static final String NOT_CONFIRMED_RESULT = "该操作未获得确认，没有执行。如用户仍需要办理，请重新发起。";

    @Override
    public int order() {
        return MiddlewareOrders.PENDING_CONFIRMATION_RELEASE;
    }

    @Override
    public Flux<AgentEvent> onAgent(Agent agent, RuntimeContext ctx, AgentInput input,
                                    Function<AgentInput, Flux<AgentEvent>> next) {
        if (!(agent instanceof ReActAgent reActAgent) || carriesConfirmation(input)) {
            return next.apply(input);
        }
        return next.apply(input).onErrorResume(IllegalStateException.class, error ->
            release(reActAgent, ctx)
                // 开始事件在报错之前已经发过一次，重跑时不再重复下发
                ? next.apply(input).filter(event -> !(event instanceof AgentStartEvent))
                : Flux.error(error));
    }

    private boolean carriesConfirmation(AgentInput input) {
        return input.msgs().stream()
            .anyMatch(msg -> msg.getMetadata() != null
                && msg.getMetadata().containsKey(Msg.METADATA_CONFIRM_RESULTS));
    }

    /** @return 确实释放了挂起的调用时为 true；其它原因的异常返回 false，原样上抛 */
    private boolean release(ReActAgent agent, RuntimeContext ctx) {
        if (agent.getStateStore() != null) {
            // 缓存里是报错那一轮的副本，以存储中的最新版本为准，保存时的版本比较才对得上
            agent.clearStateCache(ctx);
        }
        List<Msg> context = agent.getAgentState(ctx).contextMutable();
        Msg lastAssistant = MessageUtils.lastAssistantMessage(context);
        List<ToolUseBlock> asking = lastAssistant == null ? List.of()
            : lastAssistant.getContentBlocks(ToolUseBlock.class).stream()
                .filter(call -> call.getState() == ToolCallState.ASKING)
                .toList();
        if (asking.isEmpty()) {
            return false;
        }
        Map<String, ToolUseBlock> finished = new HashMap<>();
        asking.forEach(call -> finished.put(call.getId(), call.withState(ToolCallState.FINISHED)));
        MessageUtils.replaceToolUseBlocks(context, finished);
        asking.forEach(call -> context.add(notConfirmed(call, agent.getName())));
        agent.saveAgentState(ctx);
        log.info("unconfirmed tool calls released, session={}, tools={}",
            ctx == null ? null : ctx.getSessionId(), asking.stream().map(ToolUseBlock::getName).toList());
        return true;
    }

    private Msg notConfirmed(ToolUseBlock call, String agentName) {
        ToolResultBlock result = ToolResultBlock.text(NOT_CONFIRMED_RESULT)
            .withIdAndName(call.getId(), call.getName())
            .withState(ToolResultState.DENIED);
        return Msg.builder().name(agentName).role(MsgRole.TOOL).content(result).build();
    }
}
