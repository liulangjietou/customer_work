package com.richard.fyoung.customeradmin.tenant.offboarding.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.richard.fyoung.customeradmin.tenant.offboarding.entity.TenantOffboardingTask;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/** 退租任务状态迁移；所有写入都带前置状态或租约条件，返回 0 表示状态已变化。 */
public interface TenantOffboardingTaskMapper extends BaseMapper<TenantOffboardingTask> {

    TenantOffboardingTask findActive(@Param("tenantId") String tenantId);

    /** 释放旧任务的有效键并让其归档立即到期。 */
    int supersede(@Param("id") String id, @Param("nowMs") long nowMs);

    List<TenantOffboardingTask> findDueCandidates(@Param("nowMs") long nowMs, @Param("limit") int limit);

    int claim(@Param("id") String id, @Param("owner") String owner,
              @Param("nowMs") long nowMs, @Param("leaseUntilMs") long leaseUntilMs);

    int renewLease(@Param("id") String id, @Param("owner") String owner,
                   @Param("leaseUntilMs") long leaseUntilMs);

    int completeArchive(TenantOffboardingTask task);

    int markPhaseFailed(@Param("id") String id, @Param("owner") String owner, @Param("status") String status,
                        @Param("attempts") int attempts, @Param("nextAttemptAtMs") long nextAttemptAtMs,
                        @Param("error") String error, @Param("nowMs") long nowMs);

    int retry(@Param("id") String id, @Param("from") String from, @Param("to") String to,
              @Param("nowMs") long nowMs);

    int recordDownload(@Param("id") String id, @Param("nowMs") long nowMs);

    int confirmDelivery(@Param("id") String id, @Param("sha256") String sha256,
                        @Param("operator") String operator, @Param("nowMs") long nowMs);

    int approveErase(@Param("id") String id, @Param("sha256") String sha256,
                     @Param("requestId") String requestId, @Param("requestTenantId") String requestTenantId,
                     @Param("nowMs") long nowMs);

    int markEraseStarted(@Param("id") String id, @Param("owner") String owner, @Param("nowMs") long nowMs);

    /** 账单重建据此跳过已开始擦除的租户。 */
    int markTenantEraseStarted(@Param("tenantId") String tenantId, @Param("nowMs") long nowMs);

    int clearTenantContact(@Param("tenantId") String tenantId);

    int completeErase(@Param("id") String id, @Param("owner") String owner,
                      @Param("receiptJson") String receiptJson, @Param("receiptSha256") String receiptSha256,
                      @Param("nowMs") long nowMs);

    List<TenantOffboardingTask> findExpiredArchives(@Param("nowMs") long nowMs, @Param("limit") int limit);

    int markArchivePurged(@Param("id") String id, @Param("nowMs") long nowMs);
}
