package com.richard.fyoung.customerwork.capability.approval;

import com.richard.fyoung.customerwork.core.common.PageResult;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * 审批工单存储 SPI（持久化扩展点）。
 *
 * <p>默认由 {@link InMemoryApprovalStore} 提供进程内实现（离线可测、确定性）；
 * 生产可替换为 JDBC / Redis 等持久化实现（声明同类型 Bean 覆盖默认），保证审批单重启不丢失——
 * 这对涉及资金的退款审批至关重要。</p>
 *
 * <p>语义约定：</p>
 * <ul>
 *   <li>{@link #save} 是 upsert（新建或更新已有审批单）；</li>
 *   <li>{@link #update} 在审批单状态变更后持久化最新状态（实现须保证线程安全）；</li>
 *   <li>返回的 {@link ApprovalRequest} 须为同一引用或等值副本，调用方可安全操作其状态字段。</li>
 * </ul>
 * @author owlzhangfq@gmail.com
 */
public interface ApprovalStore {

    /** 保存（新建或覆盖）一张审批单。 */
    void save(ApprovalRequest request);

    /** 按 ID 查找审批单。 */
    Optional<ApprovalRequest> find(String id);

    /** 全部审批单（含已决策）。 */
    List<ApprovalRequest> findAll();

    /** 按状态过滤（如只看 PENDING）。 */
    List<ApprovalRequest> findByStatus(ApprovalStatus status);

    /** 更新审批单（状态变更后调用）。 */
    void update(ApprovalRequest request);

    /** PENDING 到最终人工决策的原子条件更新；只有一个并发决策者能成功。 */
    boolean decide(String id, ApprovalStatus target, String operator, String note, long decidedAtMs);

    /** 原子取得带 fencing token 的执行租约并累计尝试次数。 */
    boolean claimExecution(String id, int maxAttempts, long startedAtMs, String fencingToken);

    /**
     * 仅当前 fencing token 持有者可写入执行结果。
     *
     * <p>成功且审批关联了售后工单时，必须在同一次写入里标记为待同步：执行结果落库后进程随时可能退出，
     * 分两次写会丢掉“还没同步”这件事，客户会一直看到旧状态。</p>
     *
     * @param operator 款项付出的登记人
     */
    boolean completeExecution(String id, String fencingToken, String operator, boolean success, String failureReason);

    /** 当前租户已付款但业务单据尚未同步的审批单，先付款的在前；订单号可为 null。 */
    default PageResult<ApprovalRequest> pageWriteBackPending(String orderId, int page, int size) {
        List<ApprovalRequest> matched = findAll().stream()
            .filter(request -> request.getWriteBackStatus() == WriteBackStatus.PENDING)
            .filter(request -> orderId == null || orderId.equals(request.getOrderId()))
            .sorted(Comparator.comparingLong(ApprovalRequest::getExecutedAtMs))
            .toList();
        return new PageResult<>(matched.size(),
            matched.stream().skip((long) (page - 1) * size).limit(size).toList());
    }

    /** 标记业务单据已同步；重复标记无副作用。 */
    void markWriteBackSynced(String id);

    /** 全部租户的待同步积压，供监控使用。 */
    WriteBackBacklog writeBackBacklog();

    /** 把崩溃遗留且已超时的执行租约转为可重试失败态。 */
    int recoverStuckExecutions(long startedBeforeMs);

    /** 按关联售后工单号查找；同一工单至多一张审批单。 */
    default Optional<ApprovalRequest> findByRefundNo(String refundNo) {
        return refundNo == null ? Optional.empty()
            : findAll().stream().filter(request -> refundNo.equals(request.getRefundNo())).findFirst();
    }

    /** 按状态与订单号分页（均可为 null），新单在前。 */
    default PageResult<ApprovalRequest> page(ApprovalStatus status, String orderId, int page, int size) {
        List<ApprovalRequest> matched = findAll().stream()
            .filter(request -> status == null || request.getStatus() == status)
            .filter(request -> orderId == null || orderId.equals(request.getOrderId()))
            .sorted(Comparator.comparingLong(ApprovalRequest::getCreatedAtMs).reversed()
                .thenComparing(ApprovalRequest::getId, Comparator.reverseOrder()))
            .toList();
        return new PageResult<>(matched.size(),
            matched.stream().skip((long) (page - 1) * size).limit(size).toList());
    }

    /**
     * 原子取得一次超时提醒资格，保证每张审批单只提醒一次。
     * 默认不提醒：自定义存储没有记录能力时，宁可只留日志也不能每轮巡检都重复打扰。
     */
    default boolean claimReminder(String id, long remindedAtMs) {
        return false;
    }

    /** 仍有单据需要巡检的租户，巡检没有请求身份，据此逐个恢复上下文；不区分租户的存储归入默认租户。 */
    default List<String> activeTenants() {
        return List.of(TenantContext.DEFAULT);
    }

    /** 删除审批单（仅用于管理/清理，不改变业务状态机）。 */
    void delete(String id);
}
