package com.richard.fyoung.customerwork.capability.approval;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;

import com.richard.fyoung.customerwork.capability.aftersales.PendingWork;
import com.richard.fyoung.customerwork.capability.aftersales.PendingWorkPublisher;
import com.richard.fyoung.customerwork.core.common.PageResult;
import com.richard.fyoung.customerwork.infra.transaction.CustomerWorkTransactionExecutor;

import java.util.ArrayList;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.stream.Collectors;

/**
 * 待审批单服务（Human-in-the-Loop 闭环的应用层实现）。
 *
 * <p><b>为何在应用层而非绑定框架内部 confirm-sink</b>：AgentScope 2.0-RC4 的运行时确认
 * （{@code RequireUserConfirmEvent} / {@code ReActAgent.CONFIRM_SINK_KEY}）未暴露 Web 友好的
 * 公共回填 API，绑定其内部协议脆弱；而退款等动作的领域模型本就是"先生成待确认工单、人工放行后执行"。
 * 故闭环落在工单审批层，与框架 Permission ASK（工具调用层闸门）<b>互补双层</b>：</p>
 * <ul>
 *   <li>Permission ASK：把关"要不要让 Agent 调用退款工具"；</li>
 *   <li>本服务：把关"工单生成后要不要真打款"，提供 approve/deny 端点闭环。</li>
 * </ul>
 *
 * <p>存储委托给 {@link ApprovalStore} SPI：默认 {@link InMemoryApprovalStore}（进程内，离线可测），
 * 生产可声明自己的 {@link ApprovalStore} Bean（如 JDBC / Redis 实现）覆盖默认，保证审批单重启不丢失。
 * approve 后由强制装配的 {@link ApprovalExecutionHandler} 执行资金动作；缺失执行器只会留下
 * {@link ExecutionStatus#EXECUTE_FAILED}，绝不伪报已执行。</p>
 * @author owlzhangfq@gmail.com
 */
@Service
public class PendingApprovalService {

    private static final Logger log = LoggerFactory.getLogger(PendingApprovalService.class);

    /** 由执行器自动完成（非人工登记）时的操作人标识。 */
    public static final String SYSTEM_OPERATOR = "system";

    private static final String ID_PREFIX = "AP-";
    private static final int WRITE_BACK_PAGE_SIZE = 200;
    private static final long EXECUTION_LEASE_TIMEOUT_MS = 5 * 60 * 1000L;

    private final ApprovalStore store;
    /** 真实执行器无默认空实现：缺失时必须失败，不能把资金动作标成已完成。 */
    private final AtomicReference<ApprovalExecutionHandler> executionHandler =
        new AtomicReference<>(PendingApprovalService::missingExecutionHandler);
    private final AtomicReference<Consumer<ApprovalRequest>> onDeny = new AtomicReference<>(r -> { });
    private final List<ApprovalDecisionListener> decisionListeners;
    private final CustomerWorkTransactionExecutor transactions;
    /** 可为 null：无 Spring 场景不发待办提醒。 */
    private final PendingWorkPublisher pendingWorkPublisher;

    /** 仅指定存储的构造（无 Spring 场景）。 */
    public PendingApprovalService(ApprovalStore store) {
        this(store, null, List.of(), CustomerWorkTransactionExecutor.DIRECT, null);
    }

    public PendingApprovalService(ApprovalStore store, ObjectProvider<ApprovalExecutionHandler> handlerProvider) {
        this(store, handlerProvider.getIfAvailable(), List.of(), CustomerWorkTransactionExecutor.DIRECT, null);
    }

    /**
     * Spring 注入构造：使用自动装配的 ApprovalStore Bean。
     *
     * <p>必须标 {@code @Autowired}：本类同时存在无参构造，Spring 对「多构造器 + 存在无参 + 无
     * {@code @Autowired}」会回退到无参构造 → 永远用内存实现、审批单重启即丢。</p>
     */
    @Autowired
    public PendingApprovalService(ApprovalStore store,
                                  ObjectProvider<ApprovalExecutionHandler> handlerProvider,
                                  ObjectProvider<ApprovalDecisionListener> listenerProvider,
                                  ObjectProvider<CustomerWorkTransactionExecutor> transactionProvider,
                                  PendingWorkPublisher pendingWorkPublisher) {
        this(store, handlerProvider.getIfAvailable(), listenerProvider.orderedStream().toList(),
            transactionProvider.getIfAvailable(() -> CustomerWorkTransactionExecutor.DIRECT), pendingWorkPublisher);
    }

    private PendingApprovalService(ApprovalStore store, ApprovalExecutionHandler handler,
                                   List<ApprovalDecisionListener> decisionListeners,
                                   CustomerWorkTransactionExecutor transactions,
                                   PendingWorkPublisher pendingWorkPublisher) {
        this.store = store;
        this.decisionListeners = decisionListeners;
        this.transactions = transactions;
        this.pendingWorkPublisher = pendingWorkPublisher;
        if (handler != null) {
            executionHandler.set(handler);
        }
    }

    /** 无参构造（兼容旧测试与无 Spring 场景）：使用默认内存存储。 */
    public PendingApprovalService() {
        this(new InMemoryApprovalStore());
    }

    /** 登记一张待审批单（PENDING）。 */
    public ApprovalRequest submit(ApprovalType type, String sessionId,
                                  String orderId, String amount, String reason) {
        return submit(type, sessionId, orderId, amount, reason, null);
    }

    /**
     * 登记一张由售后工单产生的待审批单，审批结论会回写到该工单。
     *
     * <p>同一工单只登记一次：重试时返回原来那张，不再提醒。可以在调用方的事务里执行，待办提醒在提交后才发出。</p>
     */
    public ApprovalRequest submit(ApprovalType type, String sessionId,
                                  String orderId, String amount, String reason, String refundNo) {
        Optional<ApprovalRequest> registered = store.findByRefundNo(refundNo);
        if (registered.isPresent()) {
            log.info("approval already registered: id={}, refundNo={}", registered.get().getId(), refundNo);
            return registered.get();
        }
        String id = ID_PREFIX + UUID.randomUUID();
        ApprovalRequest req = new ApprovalRequest(id, type, sessionId, orderId, amount, reason,
            System.currentTimeMillis(), refundNo);
        store.save(req);
        log.info("approval submitted: id={}, type={}, order={}, session={}, refundNo={}",
            id, type, orderId, sessionId, refundNo);
        if (pendingWorkPublisher != null) {
            transactions.afterCommit(() -> pendingWorkPublisher.pending(pendingWork(req)));
        }
        return req;
    }

    /** 全部审批单（含已决策）。 */
    public List<ApprovalRequest> list() {
        return store.findAll();
    }

    /** 按状态过滤（如只看 PENDING）。 */
    public List<ApprovalRequest> listByStatus(ApprovalStatus status) {
        return store.findByStatus(status);
    }

    public Optional<ApprovalRequest> find(String id) {
        return store.find(id);
    }

    /** 该售后工单对应的审批单；没有则说明工单不经审批、可直接处理。 */
    public Optional<ApprovalRequest> findByRefundNo(String refundNo) {
        return store.findByRefundNo(refundNo);
    }

    /** 按状态与订单号分页（均可为 null），新单在前。 */
    public PageResult<ApprovalRequest> page(ApprovalStatus status, String orderId, int page, int size) {
        return store.page(status, orderId, page, size);
    }

    /** 人工放行：原子推进决策并取得执行租约后调用真实资金执行器。 */
    public ApprovalRequest approve(String id, String operator) {
        return approve(id, operator, null);
    }

    /** 带审批意见的放行。 */
    public ApprovalRequest approve(String id, String operator, String note) {
        decide(id, ApprovalStatus.APPROVED, operator, note);
        log.info("approval approved: id={}, operator={}", id, operator);
        executeApproval(id, Integer.MAX_VALUE);
        return require(id);
    }

    /**
     * 人工登记"款项已在线下付出"：未接入支付执行器，或执行器失败后由财务线下处理时使用。
     *
     * <p>与自动执行抢同一把执行租约，因此不会与正在进行的打款重叠，登记后巡检也不再重试；
     * 已执行、执行中或未放行的单据会被拒绝。</p>
     */
    public ApprovalRequest confirmExecution(String id, String operator) {
        ApprovalRequest current = require(id);
        String fencingToken = UUID.randomUUID().toString();
        if (!store.claimExecution(id, Integer.MAX_VALUE, System.currentTimeMillis(), fencingToken)
            || !store.completeExecution(id, fencingToken, operator, true, null)) {
            throw new IllegalStateException("approval payout cannot be confirmed: id=" + id
                + ", status=" + current.getStatus() + ", execution=" + current.getExecutionStatus());
        }
        log.info("approval payout confirmed manually: id={}, operator={}", id, operator);
        syncAfterExecution(id);
        return require(id);
    }

    /** 决策与业务单据回写在同一事务：任一失败则整体不生效，由操作员重试。 */
    private ApprovalRequest decide(String id, ApprovalStatus target, String operator, String note) {
        require(id);
        return transactions.execute(() -> {
            if (!store.decide(id, target, operator, note, System.currentTimeMillis())) {
                throw alreadyDecided(id);
            }
            ApprovalRequest decided = require(id);
            decisionListeners.forEach(listener -> listener.onDecided(decided));
            return decided;
        });
    }

    /** 钱已经付出，同步失败不得改变执行结果；待同步标记已随执行结果落库，由巡检继续补写。 */
    private void syncAfterExecution(String id) {
        try {
            writeBack(require(id));
        } catch (Exception e) {
            log.error("approval write back failed, will retry, errorCode={}, id={}",
                "APPROVAL-EXECUTED-CALLBACK-FAIL", id, e);
        }
    }

    /** 只把执行结果同步到业务单据，不触碰执行器；全部监听器成功才落标。 */
    private void writeBack(ApprovalRequest executed) {
        decisionListeners.forEach(listener -> listener.onExecuted(executed, executed.getExecutedBy()));
        if (executed.getWriteBackStatus() == WriteBackStatus.PENDING) {
            store.markWriteBackSynced(executed.getId());
        }
    }

    /** 已付款但业务单据尚未同步的审批单，先付款的在前，供人工核对；订单号可为 null。 */
    public PageResult<ApprovalRequest> pageWriteBackPending(String orderId, int page, int size) {
        return store.pageWriteBackPending(orderId, page, size);
    }

    /**
     * 人工重新同步一张已付款审批单；已同步时直接返回，不会再次付款。
     *
     * @throws IllegalStateException 款项尚未付出，或业务单据状态与付款结果对不上，需要核对后处理
     */
    public ApprovalRequest syncWriteBack(String id) {
        ApprovalRequest request = require(id);
        if (request.getExecutionStatus() != ExecutionStatus.EXECUTED) {
            throw new IllegalStateException("approval payout has not been executed: id=" + id
                + ", execution=" + request.getExecutionStatus());
        }
        if (request.getWriteBackStatus() == WriteBackStatus.PENDING) {
            writeBack(request);
        }
        return require(id);
    }

    /**
     * 巡检补写当前租户的待同步单据；单张失败不影响其余，失败的留到下一轮。
     *
     * @return 本次补写成功的张数
     */
    public int retryWriteBacks() {
        // 先取全再处理：补写成功的会离开列表，边翻页边处理会漏掉后面的
        List<ApprovalRequest> pending = new ArrayList<>();
        for (int page = 1; ; page++) {
            List<ApprovalRequest> items = store.pageWriteBackPending(null, page, WRITE_BACK_PAGE_SIZE).items();
            pending.addAll(items);
            if (items.size() < WRITE_BACK_PAGE_SIZE) {
                break;
            }
        }
        int synced = 0;
        for (ApprovalRequest request : pending) {
            try {
                writeBack(request);
                synced++;
            } catch (Exception e) {
                log.error("approval write back retry failed, errorCode={}, id={}, refundNo={}",
                    "APPROVAL-WRITEBACK-RETRY-FAIL", request.getId(), request.getRefundNo(), e);
            }
        }
        return synced;
    }

    /**
     * 超时未审批的提醒：每张单只发一次（多副本并发时由存储的条件更新裁决）。
     *
     * @return 本次是否发出提醒
     */
    boolean remindOverdue(ApprovalRequest request) {
        if (pendingWorkPublisher == null || !store.claimReminder(request.getId(), System.currentTimeMillis())) {
            return false;
        }
        pendingWorkPublisher.overdue(pendingWork(request));
        return true;
    }

    private static PendingWork pendingWork(ApprovalRequest request) {
        return new PendingWork(PendingWork.Kind.REFUND_APPROVAL, request.getId(),
            request.getOrderId(), request.getCreatedAtMs());
    }

    /**
     * 触发下游执行（如实际打款）；失败不回滚已生效的人工决策，只推进 {@link ExecutionStatus}
     * 供 {@link #retryExecutionFailures} 巡检重试与告警——避免"工单显示已放行、钱其实没动"被静默吞掉。
     */
    private boolean executeApproval(String id, int maxAttempts) {
        String fencingToken = UUID.randomUUID().toString();
        long startedAtMs = System.currentTimeMillis();
        if (!store.claimExecution(id, maxAttempts, startedAtMs, fencingToken)) {
            return false;
        }
        ApprovalRequest req = require(id);
        boolean success = false;
        String failureReason = null;
        try {
            executionHandler.get().execute(new ApprovalExecutionContext(req, req.getId(), fencingToken));
            success = true;
        } catch (Exception e) {
            failureReason = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            log.error("approval execution failed, errorCode={}, id={}, attempts={}",
                "APPROVAL-EXEC-FAIL", req.getId(), req.getExecutionAttempts(), e);
        }
        if (!store.completeExecution(id, fencingToken, SYSTEM_OPERATOR, success, failureReason)) {
            log.error("approval execution completion fenced, errorCode={}, id={}, token={}",
                "APPROVAL-EXEC-FENCED", id, fencingToken);
            return false;
        }
        if (success) {
            syncAfterExecution(id);
        }
        return true;
    }

    /**
     * 巡检重试执行失败的审批单（由 {@code ApprovalTimeoutScheduler} 定期调用）。
     *
     * <p><b>幂等性约定</b>：{@link ApprovalExecutionContext#idempotencyKey()} 固定为审批单号，
     * 下游必须持久化消费记录并按它幂等；fencing token 只用于阻止旧 worker 回写本地执行状态。</p>
     *
     * @param maxAttempts 最大执行尝试次数（含首次执行）；&lt;=1 表示不重试
     * @return 本次实际重试的审批单数
     */
    public int retryExecutionFailures(int maxAttempts) {
        store.recoverStuckExecutions(System.currentTimeMillis() - EXECUTION_LEASE_TIMEOUT_MS);
        if (maxAttempts <= 1) {
            return 0;
        }
        List<ApprovalRequest> candidates = store.findByStatus(ApprovalStatus.APPROVED).stream()
            .filter(r -> r.getExecutionStatus() == ExecutionStatus.EXECUTE_FAILED
                || r.getExecutionStatus() == ExecutionStatus.NOT_APPLICABLE)
            .filter(r -> r.getExecutionAttempts() < maxAttempts)
            .collect(Collectors.toList());
        int retried = 0;
        for (ApprovalRequest req : candidates) {
            log.info("approval execution retry: id={}, attempts={}", req.getId(), req.getExecutionAttempts());
            if (executeApproval(req.getId(), maxAttempts)) {
                retried++;
            }
        }
        return retried;
    }

    /** 人工拒绝：推进状态并触发 onDeny 回调；回调失败不影响拒绝决策本身（仅告警）。 */
    public ApprovalRequest deny(String id, String operator, String note) {
        ApprovalRequest req = decide(id, ApprovalStatus.DENIED, operator, note);
        log.info("approval denied: id={}, operator={}, note={}", id, operator, note);
        try {
            onDeny.get().accept(req);
        } catch (Exception e) {
            log.error("approval deny callback failed, errorCode={}, id={}", "APPROVAL-DENY-CALLBACK-FAIL", id, e);
        }
        return req;
    }

    /** 挂接 approve 决策回调（下游执行实际动作）。 */
    public void onApprove(Consumer<ApprovalRequest> callback) {
        executionHandler.set(callback == null
            ? PendingApprovalService::missingExecutionHandler
            : context -> callback.accept(context.request()));
    }

    /** 挂接 deny 决策回调。 */
    public void onDeny(Consumer<ApprovalRequest> callback) {
        onDeny.set(callback == null ? r -> { } : callback);
    }

    /** 单一防御点：审批单必须存在，否则 fast-fail。 */
    private ApprovalRequest require(String id) {
        return store.find(id).orElseThrow(() ->
            new NoSuchElementException("approval not found: " + id));
    }

    private IllegalStateException alreadyDecided(String id) {
        ApprovalRequest request = require(id);
        return new IllegalStateException(
            "approval already decided: id=" + id + ", status=" + request.getStatus());
    }

    private static void missingExecutionHandler(ApprovalExecutionContext context) {
        throw new IllegalStateException("approval execution handler not configured");
    }

    /** 暴露存储层（供审批超时巡检等运维任务使用）。 */
    ApprovalStore getStore() {
        return store;
    }
}
