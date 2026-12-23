package com.richard.fyoung.customeradmin.tenant.offboarding.service;

import com.richard.fyoung.customeradmin.tenant.offboarding.TenantOffboardingProperties;
import com.richard.fyoung.customeradmin.tenant.offboarding.TenantOffboardingStatus;
import com.richard.fyoung.customeradmin.tenant.offboarding.entity.TenantOffboardingTask;
import com.richard.fyoung.customeradmin.tenant.offboarding.storage.TenantArchiveStorage;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/** 退租任务的租约 Worker：执行归档与擦除，并清理到期的归档包。不依赖 admin 全局调度开关。 */
@Component
public class TenantOffboardingWorker implements DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(TenantOffboardingWorker.class);

    /** 一个线程执行任务，一个线程续租；续租不能排在长任务后面。 */
    private static final int POOL_SIZE = 2;
    private static final int HEARTBEATS_PER_LEASE = 3;

    private final TenantOffboardingProperties properties;
    private final TenantOffboardingTaskService taskService;
    private final TenantOffboardingProcessor processor;
    private final TenantArchiveStorage archiveStorage;
    private final ThreadPoolTaskScheduler scheduler = new ThreadPoolTaskScheduler();

    public TenantOffboardingWorker(TenantOffboardingProperties properties,
                                   TenantOffboardingTaskService taskService,
                                   TenantOffboardingProcessor processor,
                                   TenantArchiveStorage archiveStorage) {
        this.properties = properties;
        this.taskService = taskService;
        this.processor = processor;
        this.archiveStorage = archiveStorage;
        scheduler.setPoolSize(POOL_SIZE);
        scheduler.setThreadNamePrefix("tenant-offboarding-");
        scheduler.setDaemon(true);
        scheduler.initialize();
    }

    @PostConstruct
    public void start() {
        if (!properties.isWorkerEnabled()) {
            return;
        }
        Duration interval = Duration.ofMillis(properties.getScanIntervalMs());
        scheduler.scheduleWithFixedDelay(this::dispatchSafely, Instant.now().plus(interval), interval);
        log.info("tenant offboarding worker started, scanIntervalMs={}", properties.getScanIntervalMs());
    }

    void dispatchSafely() {
        try {
            taskService.claimDue().forEach(this::process);
            purgeExpiredArchives();
        } catch (Exception e) {
            log.error("tenant offboarding scan failed, code={}", "TENANT-OFFBOARDING-SCAN-FAIL", e);
        }
    }

    private void process(TenantOffboardingTask task) {
        AtomicBoolean leaseLost = new AtomicBoolean();
        Duration heartbeat = Duration.ofMillis(Math.max(1, properties.getLeaseMs() / HEARTBEATS_PER_LEASE));
        ScheduledFuture<?> renewal = scheduler.scheduleAtFixedRate(
            () -> renew(task, leaseLost), Instant.now().plus(heartbeat), heartbeat);
        Runnable checkpoint = () -> {
            if (leaseLost.get()) {
                throw new IllegalStateException("tenant offboarding lease lost");
            }
        };
        try {
            if (task.currentStatus() == TenantOffboardingStatus.ERASING) {
                processor.erase(task, checkpoint);
            } else {
                processor.archive(task, checkpoint);
            }
        } catch (ArchiveStaleException e) {
            log.error("tenant erase aborted before deletion, code={}, taskId={}, tenantId={}, reason={}",
                "TENANT-OFFBOARDING-ARCHIVE-STALE", task.getId(), task.getTenantId(), e.getMessage());
            taskService.markStale(task, e);
        } catch (Exception e) {
            log.error("tenant offboarding task failed, code={}, taskId={}, tenantId={}, status={}",
                "TENANT-OFFBOARDING-TASK-FAIL", task.getId(), task.getTenantId(), task.getStatus(), e);
            taskService.markFailed(task, e);
        } finally {
            renewal.cancel(false);
        }
    }

    /** 续租查询本身失败不立即判丢失：租约到期前下一次心跳仍可能成功。 */
    private void renew(TenantOffboardingTask task, AtomicBoolean leaseLost) {
        try {
            if (!taskService.renewLease(task)) {
                leaseLost.set(true);
            }
        } catch (Exception e) {
            log.error("tenant offboarding lease renewal failed, code={}, taskId={}",
                "TENANT-OFFBOARDING-RENEW-FAIL", task.getId(), e);
        }
    }

    private void purgeExpiredArchives() {
        for (TenantOffboardingTask task : taskService.expiredArchives()) {
            try {
                archiveStorage.delete(task.getArchiveObject());
                taskService.markArchivePurged(task);
                log.info("tenant archive purged, taskId={}, tenantId={}", task.getId(), task.getTenantId());
            } catch (Exception e) {
                log.error("tenant archive purge failed, code={}, taskId={}",
                    "TENANT-OFFBOARDING-PURGE-FAIL", task.getId(), e);
            }
        }
    }

    @Override
    public void destroy() {
        scheduler.shutdown();
    }
}
