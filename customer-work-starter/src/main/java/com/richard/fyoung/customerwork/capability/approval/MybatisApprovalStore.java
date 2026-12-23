package com.richard.fyoung.customerwork.capability.approval;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.core.metadata.IPage;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.richard.fyoung.customerwork.core.common.PageResult;
import com.richard.fyoung.customerwork.safety.tenant.CrossTenantOperations;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import com.richard.fyoung.customerwork.capability.approval.entity.ApprovalBacklogDO;
import com.richard.fyoung.customerwork.capability.approval.entity.ApprovalRequestDO;
import com.richard.fyoung.customerwork.capability.approval.mapper.ApprovalMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * MyBatis-Plus 审批工单存储（生产实现：补齐 {@code human-approval.store-mode=jdbc} 的持久化落地）。
 *
 * <p>把审批工单结构化写入 {@code cw_approval} 表，保证应用重启 / 多实例部署下审批单不丢失——
 * 这对涉及资金的退款审批至关重要（进程内 {@link InMemoryApprovalStore} 重启即清空）。</p>
 *
 * <p>由 {@link ApprovalConfig} 按 {@code human-approval.store-mode=jdbc} 装配；建表与种子由
 * Flyway 统一负责。领域对象 {@link ApprovalRequest} 与持久化对象
 * {@link ApprovalRequestDO} 的转换在本类内完成（读回走 {@code reconstruct}，跳过状态机校验）。</p>
 * @author owlzhangfq@gmail.com
 */
public class MybatisApprovalStore implements ApprovalStore {

    private static final Logger log = LoggerFactory.getLogger(MybatisApprovalStore.class);

    private final ApprovalMapper mapper;

    public MybatisApprovalStore(ApprovalMapper mapper) {
        this.mapper = mapper;
    }

    @Override
    public void save(ApprovalRequest request) {
        if (request == null || request.getId() == null) {
            return;
        }
        try {
            mapper.upsert(toDO(request));
        } catch (Exception e) {
            // 捕获 Exception：连接池获取连接失败时抛出 HikariPool$PoolInitializationException
            // （RuntimeException），非 SQLException 子类，必须一并兜住
            log.error("[MybatisApprovalStore] save failed, errorCode={}, id={}",
                "APPROVAL-STORE-SAVE-FAIL", request.getId(), e);
            throw new IllegalStateException("failed to save approval: " + request.getId(), e);
        }
    }

    @Override
    public void update(ApprovalRequest request) {
        save(request);
    }

    @Override
    public boolean decide(String id, ApprovalStatus target, String operator, String note, long decidedAtMs) {
        return mapper.decide(id, target.name(), operator, note, decidedAtMs) == 1;
    }

    @Override
    public boolean claimExecution(String id, int maxAttempts, long startedAtMs, String fencingToken) {
        return mapper.claimExecution(id, maxAttempts,
            ApprovalRequest.executionMarker(startedAtMs, fencingToken)) == 1;
    }

    @Override
    public boolean completeExecution(String id, String fencingToken, String operator,
                                     boolean success, String failureReason) {
        ApprovalRequest request = find(id).orElse(null);
        if (request == null || request.getExecutionStatus() != ExecutionStatus.EXECUTING
            || request.getExecutionFailureReason() == null
            || !request.getExecutionFailureReason().endsWith(":" + fencingToken)) {
            return false;
        }
        String marker = request.getExecutionFailureReason();
        return mapper.completeExecution(id, marker,
            success ? ExecutionStatus.EXECUTED.name() : ExecutionStatus.EXECUTE_FAILED.name(),
            success ? null : failureReason, success ? operator : null, success ? System.currentTimeMillis() : 0) == 1;
    }

    @Override
    public PageResult<ApprovalRequest> pageWriteBackPending(String orderId, int page, int size) {
        IPage<ApprovalRequestDO> rows = mapper.selectPage(Page.of(page, size), scoped()
            .eq("write_back_status", WriteBackStatus.PENDING.name())
            .eq(orderId != null, "order_id", orderId)
            .orderByAsc("executed_at_ms", "id"));
        return new PageResult<>(rows.getTotal(), toDomainList(rows.getRecords()));
    }

    @Override
    public void markWriteBackSynced(String id) {
        mapper.markWriteBackSynced(id);
    }

    @Override
    public WriteBackBacklog writeBackBacklog() {
        ApprovalBacklogDO backlog = CrossTenantOperations.execute(mapper::selectWriteBackBacklog);
        return new WriteBackBacklog(backlog.getPendingCount(), backlog.getOldestExecutedAtMs());
    }

    @Override
    public int recoverStuckExecutions(long startedBeforeMs) {
        return mapper.recoverStuckExecutions(startedBeforeMs);
    }

    @Override
    public Optional<ApprovalRequest> find(String id) {
        try {
            ApprovalRequestDO entity = mapper.selectOne(scoped().eq("id", id));
            return entity == null ? Optional.empty() : Optional.of(toDomain(entity));
        } catch (Exception e) {
            log.error("[MybatisApprovalStore] find failed, errorCode={}, id={}", "APPROVAL-STORE-FIND-FAIL", id, e);
            throw new IllegalStateException("failed to find approval: " + id, e);
        }
    }

    @Override
    public List<ApprovalRequest> findAll() {
        try {
            return toDomainList(mapper.selectList(scoped()));
        } catch (Exception e) {
            log.error("[MybatisApprovalStore] findAll failed, errorCode={}", "APPROVAL-STORE-FINDALL-FAIL", e);
            throw new IllegalStateException("failed to list approvals", e);
        }
    }

    @Override
    public List<ApprovalRequest> findByStatus(ApprovalStatus status) {
        try {
            return toDomainList(mapper.selectList(scoped().eq("status", status.name())));
        } catch (Exception e) {
            log.error("[MybatisApprovalStore] findByStatus failed, errorCode={}, status={}",
                "APPROVAL-STORE-FINDBYSTATUS-FAIL", status, e);
            throw new IllegalStateException("failed to list approvals by status: " + status, e);
        }
    }

    @Override
    public Optional<ApprovalRequest> findByRefundNo(String refundNo) {
        if (refundNo == null) {
            return Optional.empty();
        }
        return mapper.selectList(scoped().eq("refund_no", refundNo).last("LIMIT 1"))
            .stream().findFirst().map(this::toDomain);
    }

    @Override
    public PageResult<ApprovalRequest> page(ApprovalStatus status, String orderId, int page, int size) {
        IPage<ApprovalRequestDO> rows = mapper.selectPage(Page.of(page, size), scoped()
            .eq(status != null, "status", status == null ? null : status.name())
            .eq(orderId != null, "order_id", orderId)
            .orderByDesc("created_at_ms", "id"));
        return new PageResult<>(rows.getTotal(), toDomainList(rows.getRecords()));
    }

    @Override
    public boolean claimReminder(String id, long remindedAtMs) {
        return mapper.claimReminder(id, remindedAtMs) == 1;
    }

    /** 巡检没有请求身份，这里只读出租户编码；单据仍由巡检逐租户恢复上下文后处理。 */
    @Override
    public List<String> activeTenants() {
        return CrossTenantOperations.execute(mapper::selectActiveTenants);
    }

    @Override
    public void delete(String id) {
        try {
            mapper.deleteById(id);
        } catch (Exception e) {
            log.error("[MybatisApprovalStore] delete failed, errorCode={}, id={}", "APPROVAL-STORE-DELETE-FAIL", id, e);
            throw new IllegalStateException("failed to delete approval: " + id, e);
        }
    }

    private List<ApprovalRequest> toDomainList(List<ApprovalRequestDO> rows) {
        List<ApprovalRequest> result = new ArrayList<>();
        for (ApprovalRequestDO row : rows) {
            result.add(toDomain(row));
        }
        return result;
    }

    /**
     * 查询显式限定当前租户：未启用租户插件的部署里，审批单与售后工单也必须按同一租户对应，
     * 不能凭单号读到其他租户的审批。没有租户上下文时不附加条件，由租户插件决定是否放行。
     */
    private static QueryWrapper<ApprovalRequestDO> scoped() {
        return new QueryWrapper<ApprovalRequestDO>()
            .eq(TenantContext.isPresent(), "tenant_id", TenantContext.get());
    }

    /** 领域对象 → 持久化对象（枚举以 name 落库）。 */
    private ApprovalRequestDO toDO(ApprovalRequest request) {
        ApprovalRequestDO entity = new ApprovalRequestDO();
        entity.setTenantId(TenantContext.require());
        entity.setId(request.getId());
        entity.setType(request.getType().name());
        entity.setSessionId(request.getSessionId());
        entity.setOrderId(request.getOrderId());
        entity.setAmount(request.getAmount());
        entity.setReason(request.getReason());
        entity.setCreatedAtMs(request.getCreatedAtMs());
        entity.setStatus(request.getStatus().name());
        entity.setOperator(request.getOperator());
        entity.setDecisionNote(request.getDecisionNote());
        entity.setDecidedAtMs(request.getDecidedAtMs());
        entity.setExecutionStatus(request.getExecutionStatus().name());
        entity.setExecutionFailureReason(request.getExecutionFailureReason());
        entity.setExecutionAttempts(request.getExecutionAttempts());
        entity.setRefundNo(request.getRefundNo());
        return entity;
    }

    /** 持久化对象 → 领域对象（走包级 reconstruct，跳过状态机校验，仅把已发生的决策读回内存）。 */
    private ApprovalRequest toDomain(ApprovalRequestDO entity) {
        return ApprovalRequest.reconstruct(
            entity.getId(),
            ApprovalType.valueOf(entity.getType()),
            entity.getSessionId(),
            entity.getOrderId(),
            entity.getAmount(),
            entity.getReason(),
            entity.getCreatedAtMs(),
            ApprovalStatus.valueOf(entity.getStatus()),
            entity.getOperator(),
            entity.getDecisionNote(),
            entity.getDecidedAtMs(),
            ExecutionStatus.valueOf(entity.getExecutionStatus()),
            entity.getExecutionFailureReason(),
            entity.getExecutionAttempts(),
            entity.getRefundNo(),
            entity.getExecutedBy(),
            entity.getExecutedAtMs(),
            WriteBackStatus.valueOf(entity.getWriteBackStatus()));
    }
}
