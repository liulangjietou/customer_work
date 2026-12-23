package com.richard.fyoung.customeradmin.tenant.offboarding.service;

import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.common.result.ResultCode;
import com.richard.fyoung.customeradmin.governance.change.entity.AiGovernedChangeRequest;
import com.richard.fyoung.customeradmin.governance.change.mapper.GovernedChangeRequestMapper;
import com.richard.fyoung.customeradmin.governance.change.service.GovernanceAuditWriter;
import com.richard.fyoung.customeradmin.tenant.offboarding.TenantDataDisposition;
import com.richard.fyoung.customeradmin.tenant.offboarding.TenantOffboardingProperties;
import com.richard.fyoung.customeradmin.tenant.offboarding.TenantOffboardingStatus;
import com.richard.fyoung.customeradmin.tenant.offboarding.data.TenantDataItem;
import com.richard.fyoung.customeradmin.tenant.offboarding.data.TenantDataResidual;
import com.richard.fyoung.customeradmin.tenant.offboarding.entity.TenantOffboardingItem;
import com.richard.fyoung.customeradmin.tenant.offboarding.entity.TenantOffboardingTask;
import com.richard.fyoung.customeradmin.tenant.offboarding.mapper.TenantOffboardingItemMapper;
import com.richard.fyoung.customeradmin.tenant.offboarding.mapper.TenantOffboardingTaskMapper;
import com.richard.fyoung.customerwork.safety.tenant.CrossTenantOperations;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.lang.management.ManagementFactory;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 退租任务的状态机：每次迁移都带前置状态或租约条件，命中 0 行即视为状态已被别处改变。
 *
 * <p>任务的 tenant_id 是退租租户，操作者却身处控制面租户，因此全部走跨租户白名单；
 * 调用方的控制面权限由 Controller 校验。</p>
 */
@Service
public class TenantOffboardingTaskService {

    private static final int BATCH_SIZE = 1;
    private static final int PURGE_BATCH_SIZE = 20;
    private static final int ERROR_MAX_LENGTH = 1000;
    private static final String AUDIT_ERASE_COMPLETED = "ERASE_COMPLETED";

    private final TenantOffboardingTaskMapper taskMapper;
    private final TenantOffboardingItemMapper itemMapper;
    private final GovernedChangeRequestMapper requestMapper;
    private final GovernanceAuditWriter auditWriter;
    private final TenantOffboardingProperties properties;
    private final String ownerPrefix = ManagementFactory.getRuntimeMXBean().getName();

    public TenantOffboardingTaskService(TenantOffboardingTaskMapper taskMapper,
                                        TenantOffboardingItemMapper itemMapper,
                                        GovernedChangeRequestMapper requestMapper,
                                        GovernanceAuditWriter auditWriter,
                                        TenantOffboardingProperties properties) {
        this.taskMapper = taskMapper;
        this.itemMapper = itemMapper;
        this.requestMapper = requestMapper;
        this.auditWriter = auditWriter;
        this.properties = properties;
    }

    public TenantOffboardingTask findActive(String tenantId) {
        return CrossTenantOperations.execute(() -> taskMapper.findActive(tenantId));
    }

    public List<TenantOffboardingItem> items(String taskId) {
        return CrossTenantOperations.execute(() -> itemMapper.listByTask(taskId));
    }

    /** 新建归档任务；已有归档但尚未擦除时取代旧任务，旧归档立即失效。 */
    @Transactional(rollbackFor = Exception.class)
    public TenantOffboardingTask create(String tenantId, Long operatorId, String operatorName) {
        return CrossTenantOperations.execute(() -> {
            long now = System.currentTimeMillis();
            TenantOffboardingTask active = taskMapper.findActive(tenantId);
            if (active != null && (!active.currentStatus().replaceable()
                || taskMapper.supersede(active.getId(), now) != 1)) {
                throw stateConflict("该租户正在归档或已进入擦除，不能重新归档");
            }
            TenantOffboardingTask task = new TenantOffboardingTask();
            task.setId(UUID.randomUUID().toString());
            task.setTenantId(tenantId);
            task.setActiveKey(tenantId);
            task.setStatus(TenantOffboardingStatus.ARCHIVING.name());
            task.setRequestedBy(operatorId);
            task.setRequestedByName(operatorName);
            task.setDownloadCount(0);
            task.setAttempts(0);
            task.setNextAttemptAtMs(now);
            task.setLeaseUntilMs(0L);
            task.setCreatedAtMs(now);
            task.setUpdatedAtMs(now);
            try {
                taskMapper.insert(task);
            } catch (DuplicateKeyException e) {
                throw stateConflict("该租户已有进行中的归档任务");
            }
            return task;
        });
    }

    /** 每次只认领一个任务：归档要占用磁盘与数据库快照，不在一个实例内并行。 */
    public List<TenantOffboardingTask> claimDue() {
        return CrossTenantOperations.execute(() -> {
            long now = System.currentTimeMillis();
            List<TenantOffboardingTask> claimed = new ArrayList<>();
            for (TenantOffboardingTask task : taskMapper.findDueCandidates(now, BATCH_SIZE)) {
                String owner = ownerPrefix + ":" + UUID.randomUUID();
                if (taskMapper.claim(task.getId(), owner, now, now + properties.getLeaseMs()) == 1) {
                    task.setLeaseOwner(owner);
                    claimed.add(task);
                }
            }
            return claimed;
        });
    }

    public boolean renewLease(TenantOffboardingTask task) {
        long until = System.currentTimeMillis() + properties.getLeaseMs();
        return CrossTenantOperations.execute(
            () -> taskMapper.renewLease(task.getId(), task.getLeaseOwner(), until)) == 1;
    }

    /** 归档包已上传并核对后登记清单；只保存有数据的项。 */
    @Transactional(rollbackFor = Exception.class)
    public void completeArchive(TenantOffboardingTask task, String objectKey, long bytes, String sha256,
                                List<TenantDataItem> items) {
        CrossTenantOperations.run(() -> {
            long now = System.currentTimeMillis();
            task.setArchiveObject(objectKey);
            task.setArchiveBytes(bytes);
            task.setArchiveSha256(sha256);
            task.setArchivedAtMs(now);
            task.setArchiveExpiresAtMs(now + Duration.ofDays(properties.getArchiveRetentionDays()).toMillis());
            requireChanged(taskMapper.completeArchive(task));
            itemMapper.deleteByTask(task.getId());
            for (TenantDataItem item : items) {
                if (item.count() > 0 || item.sha256() != null) {
                    itemMapper.insert(toEntity(task, item));
                }
            }
        });
    }

    /** 自动退避重试；次数用尽后停在失败状态等待人工重试。 */
    public void markFailed(TenantOffboardingTask task, Exception error) {
        boolean erasing = task.currentStatus() == TenantOffboardingStatus.ERASING;
        int attempts = task.getAttempts() + 1;
        TenantOffboardingStatus next = attempts < properties.getMaxAttempts() ? task.currentStatus()
            : erasing ? TenantOffboardingStatus.ERASE_FAILED : TenantOffboardingStatus.ARCHIVE_FAILED;
        long backoff = Math.min(properties.getMaxBackoffMs(),
            properties.getBaseBackoffMs() << Math.min(attempts - 1, 10));
        markPhaseFailed(task, next, attempts, backoff, error);
    }

    public void markStale(TenantOffboardingTask task, ArchiveStaleException error) {
        markPhaseFailed(task, TenantOffboardingStatus.ARCHIVE_STALE, 0, 0L, error);
    }

    public void retry(TenantOffboardingTask task) {
        TenantOffboardingStatus target = switch (task.currentStatus()) {
            case ARCHIVE_FAILED -> TenantOffboardingStatus.ARCHIVING;
            case ERASE_FAILED -> TenantOffboardingStatus.ERASING;
            default -> throw stateConflict("只有失败的任务可以重试");
        };
        requireChanged(CrossTenantOperations.execute(() -> taskMapper.retry(
            task.getId(), task.getStatus(), target.name(), System.currentTimeMillis())));
    }

    public void recordDownload(TenantOffboardingTask task) {
        CrossTenantOperations.execute(() -> taskMapper.recordDownload(task.getId(), System.currentTimeMillis()));
    }

    public void confirmDelivery(TenantOffboardingTask task, String sha256, String operatorName) {
        requireChanged(CrossTenantOperations.execute(() -> taskMapper.confirmDelivery(
            task.getId(), sha256, operatorName, System.currentTimeMillis())));
    }

    /** 双人复核通过后的唯一入口；真正删除由 Worker 异步执行。 */
    public void approveErase(TenantEraseCommand command, String requestId, String requestTenantId) {
        requireChanged(CrossTenantOperations.execute(() -> taskMapper.approveErase(command.taskId(),
            command.archiveSha256(), requestId, requestTenantId, System.currentTimeMillis())));
    }

    /**
     * 核对通过、即将删除第一条数据。租户上的标记须与任务同事务提交：
     * 日账单重建据它跳过该租户，标记必须先于调用日志被删除而可见。
     */
    @Transactional(rollbackFor = Exception.class)
    public void startErase(TenantOffboardingTask task) {
        CrossTenantOperations.run(() -> {
            long now = System.currentTimeMillis();
            requireChanged(taskMapper.markTenantEraseStarted(task.getTenantId(), now));
            requireChanged(taskMapper.markEraseStarted(task.getId(), task.getLeaseOwner(), now));
            task.setEraseStartedAtMs(now);
        });
    }

    /** 记录复查结果并清空租户联系信息。 */
    @Transactional(rollbackFor = Exception.class)
    public void recordResiduals(TenantOffboardingTask task, List<TenantDataResidual> residuals) {
        CrossTenantOperations.run(() -> {
            List<String> archived = itemMapper.listByTask(task.getId()).stream()
                .map(item -> itemKey(item.getStoreName(), item.getItemName())).toList();
            for (TenantDataResidual residual : residuals) {
                boolean relevant = residual.disposition() == TenantDataDisposition.ERASE_ONLY
                    || residual.residual() != null && residual.residual() > 0
                    || archived.contains(itemKey(residual.store(), residual.name()));
                if (relevant) {
                    itemMapper.upsertResidual(toEntity(task, residual));
                }
            }
            taskMapper.clearTenantContact(task.getTenantId());
        });
    }

    /** 回执落库与审计链追加同事务，任何一方失败都不算擦除完成。 */
    @Transactional(rollbackFor = Exception.class)
    public void completeErase(TenantOffboardingTask task, String receiptJson, String receiptSha256) {
        requireChanged(CrossTenantOperations.execute(() -> taskMapper.completeErase(
            task.getId(), task.getLeaseOwner(), receiptJson, receiptSha256, System.currentTimeMillis())));
        TenantContext.runWith(task.getGovernedTenantId(), () -> {
            AiGovernedChangeRequest request = requestMapper.selectById(task.getGovernedRequestId());
            if (request == null) {
                throw new IllegalStateException("governed erase request is missing: " + task.getGovernedRequestId());
            }
            auditWriter.append(request, AUDIT_ERASE_COMPLETED, null, null,
                "tenant=" + task.getTenantId() + ", receiptSha256=" + receiptSha256, LocalDateTime.now());
        });
    }

    public List<TenantOffboardingTask> expiredArchives() {
        return CrossTenantOperations.execute(
            () -> taskMapper.findExpiredArchives(System.currentTimeMillis(), PURGE_BATCH_SIZE));
    }

    public void markArchivePurged(TenantOffboardingTask task) {
        CrossTenantOperations.execute(() -> taskMapper.markArchivePurged(task.getId(), System.currentTimeMillis()));
    }

    static String itemKey(String store, String name) {
        return store + "/" + name;
    }

    private void markPhaseFailed(TenantOffboardingTask task, TenantOffboardingStatus next, int attempts,
                                 long backoffMs, Exception error) {
        long now = System.currentTimeMillis();
        CrossTenantOperations.execute(() -> taskMapper.markPhaseFailed(task.getId(), task.getLeaseOwner(),
            next.name(), attempts, now + backoffMs, summarize(error), now));
    }

    private TenantOffboardingItem toEntity(TenantOffboardingTask task, TenantDataItem item) {
        TenantOffboardingItem entity = newItem(task, item.store(), item.name(), item.disposition(), item.note());
        entity.setArchivedCount(item.count());
        entity.setArchivedBytes(item.bytes());
        entity.setArchivedSha256(item.sha256());
        return entity;
    }

    private TenantOffboardingItem toEntity(TenantOffboardingTask task, TenantDataResidual residual) {
        TenantOffboardingItem entity = newItem(task, residual.store(), residual.name(),
            residual.disposition(), residual.note());
        entity.setResidualCount(residual.residual());
        return entity;
    }

    private TenantOffboardingItem newItem(TenantOffboardingTask task, String store, String name,
                                          TenantDataDisposition disposition, String note) {
        TenantOffboardingItem entity = new TenantOffboardingItem();
        entity.setTenantId(task.getTenantId());
        entity.setTaskId(task.getId());
        entity.setStoreName(store);
        entity.setItemName(name);
        entity.setDisposition(disposition.name());
        entity.setNote(note);
        return entity;
    }

    private static void requireChanged(int changed) {
        if (changed != 1) {
            throw stateConflict("退租任务状态已变化，请刷新后重试");
        }
    }

    private static BizException stateConflict(String message) {
        return new BizException(ResultCode.TENANT_OFFBOARDING_STATE_CONFLICT, message);
    }

    private static String summarize(Exception error) {
        String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
        return message.length() <= ERROR_MAX_LENGTH ? message : message.substring(0, ERROR_MAX_LENGTH);
    }
}
