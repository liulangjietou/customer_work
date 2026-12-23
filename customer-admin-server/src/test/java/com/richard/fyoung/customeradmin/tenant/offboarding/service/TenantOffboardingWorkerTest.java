package com.richard.fyoung.customeradmin.tenant.offboarding.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.richard.fyoung.customeradmin.tenant.offboarding.TenantOffboardingProperties;
import com.richard.fyoung.customeradmin.tenant.offboarding.TenantOffboardingStatus;
import com.richard.fyoung.customeradmin.tenant.offboarding.entity.TenantOffboardingTask;
import com.richard.fyoung.customeradmin.tenant.offboarding.storage.TenantArchiveStorage;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class TenantOffboardingWorkerTest {

    private final TenantOffboardingTaskService taskService = mock(TenantOffboardingTaskService.class);
    private final TenantOffboardingProcessor processor = mock(TenantOffboardingProcessor.class);
    private final TenantArchiveStorage storage = mock(TenantArchiveStorage.class);
    private TenantOffboardingWorker worker;

    @BeforeEach
    void setUp() {
        TenantOffboardingProperties properties = new TenantOffboardingProperties();
        properties.setWorkerEnabled(false);
        properties.setLeaseMs(60);
        worker = new TenantOffboardingWorker(properties, taskService, processor, storage);
    }

    @AfterEach
    void tearDown() {
        worker.destroy();
    }

    @Test
    void erase_shouldStopAtNextCheckpointAfterLeaseIsLost() throws Exception {
        TenantOffboardingTask task = task(TenantOffboardingStatus.ERASING);
        when(taskService.claimDue()).thenReturn(List.of(task));
        when(taskService.renewLease(task)).thenReturn(false);
        doAnswer(invocation -> {
            Runnable checkpoint = invocation.getArgument(1);
            long deadline = System.currentTimeMillis() + 5_000;
            while (System.currentTimeMillis() < deadline) {
                checkpoint.run();
                Thread.sleep(5);
            }
            return null;
        }).when(processor).erase(eq(task), any());

        worker.dispatchSafely();

        verify(taskService).markFailed(eq(task), argThat(error -> error.getMessage().contains("lease lost")));
    }

    @Test
    void erase_shouldMarkStaleWithoutRetryWhenArchiveNoLongerMatches() throws Exception {
        TenantOffboardingTask task = task(TenantOffboardingStatus.ERASING);
        ArchiveStaleException stale = new ArchiveStaleException(List.of("admin-db/ai_agent.jsonl"));
        when(taskService.claimDue()).thenReturn(List.of(task));
        doThrow(stale).when(processor).erase(eq(task), any());

        worker.dispatchSafely();

        verify(taskService).markStale(task, stale);
        verify(taskService, never()).markFailed(any(), any());
    }

    @Test
    void purge_shouldKeepRecordWhenObjectDeletionFailsAndContinueWithOthers() throws Exception {
        TenantOffboardingTask broken = task(TenantOffboardingStatus.ERASED);
        broken.setArchiveObject("broken.zip");
        TenantOffboardingTask healthy = task(TenantOffboardingStatus.ERASED);
        healthy.setArchiveObject("healthy.zip");
        when(taskService.expiredArchives()).thenReturn(List.of(broken, healthy));
        doThrow(new IllegalStateException("minio down")).when(storage).delete("broken.zip");

        worker.dispatchSafely();

        verify(taskService, never()).markArchivePurged(broken);
        verify(taskService).markArchivePurged(healthy);
    }

    private static TenantOffboardingTask task(TenantOffboardingStatus status) {
        TenantOffboardingTask task = new TenantOffboardingTask();
        task.setId(status.name() + System.nanoTime());
        task.setTenantId("acme");
        task.setStatus(status.name());
        return task;
    }
}
