package com.richard.fyoung.customeradmin.aiconfig.model.service;

import com.richard.fyoung.customeradmin.aiconfig.model.domain.ModelHealthErrorCategory;
import com.richard.fyoung.customeradmin.aiconfig.model.domain.ModelHealthStatus;
import com.richard.fyoung.customeradmin.aiconfig.model.domain.ModelProbeSource;
import com.richard.fyoung.customeradmin.aiconfig.model.config.ModelHealthMonitorProperties;
import com.richard.fyoung.customeradmin.aiconfig.model.dto.ModelHealthEventVO;
import com.richard.fyoung.customeradmin.aiconfig.model.dto.ModelHealthOverrideRequest;
import com.richard.fyoung.customeradmin.aiconfig.model.dto.ModelHealthSnapshotVO;
import com.richard.fyoung.customeradmin.aiconfig.model.dto.ModelTestResult;
import com.richard.fyoung.customeradmin.aiconfig.model.entity.AiModelConfig;
import com.richard.fyoung.customeradmin.aiconfig.model.mapper.AiModelConfigMapper;
import com.richard.fyoung.customeradmin.aiconfig.model.runtime.AdminModelFactory;
import com.richard.fyoung.customeradmin.aiconfig.secret.service.SecretRefService;
import com.richard.fyoung.customeradmin.common.constant.ConnectivityTestStatus;
import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customeradmin.common.result.ResultCode;
import com.richard.fyoung.customeradmin.tenant.AdminTenantProperties;
import com.richard.fyoung.customerwork.safety.security.HttpTargetForbiddenException;
import com.richard.fyoung.customerwork.safety.security.ModelEndpointPolicy;
import com.richard.fyoung.customerwork.safety.tenant.CrossTenantOperations;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/** 模型健康探测、错误分类和健康历史读取。 */
@Service
public class ModelHealthService {

    private static final Logger log = LoggerFactory.getLogger(ModelHealthService.class);
    private static final long MIN_TIMEOUT_SECONDS = 1L;
    private static final long MAX_TIMEOUT_SECONDS = 300L;
    private static final int MAX_MESSAGE_LENGTH = 500;

    private final ModelConfigAccess modelConfigAccess;
    private final AiModelConfigMapper modelConfigMapper;
    private final SecretRefService secretRefService;
    private final AdminModelFactory modelFactory;
    private final ModelHealthStore healthStore;
    private final ModelHealthCoordinator healthCoordinator;
    private final AdminTenantProperties tenantProperties;
    private final ModelEndpointPolicy endpointPolicy;
    private final ModelHealthMonitorProperties monitorProperties;
    private final ThreadPoolTaskExecutor probeExecutor;
    private final ThreadPoolTaskScheduler timeoutScheduler;

    public ModelHealthService(ModelConfigAccess modelConfigAccess,
                              AiModelConfigMapper modelConfigMapper,
                              SecretRefService secretRefService,
                              AdminModelFactory modelFactory,
                              ModelHealthStore healthStore,
                              ModelHealthCoordinator healthCoordinator,
                              AdminTenantProperties tenantProperties,
                              ModelEndpointPolicy endpointPolicy,
                              ModelHealthMonitorProperties monitorProperties,
                              @Qualifier("modelHealthProbeExecutor") ThreadPoolTaskExecutor probeExecutor,
                              @Qualifier("modelHealthTimeoutScheduler") ThreadPoolTaskScheduler timeoutScheduler) {
        this.modelConfigAccess = modelConfigAccess;
        this.modelConfigMapper = modelConfigMapper;
        this.secretRefService = secretRefService;
        this.modelFactory = modelFactory;
        this.healthStore = healthStore;
        this.healthCoordinator = healthCoordinator;
        this.tenantProperties = tenantProperties;
        this.endpointPolicy = endpointPolicy;
        this.monitorProperties = monitorProperties;
        this.probeExecutor = probeExecutor;
        this.timeoutScheduler = timeoutScheduler;
    }

    public CompletableFuture<ModelTestResult> probe(Long id, ModelProbeSource source) {
        AiModelConfig model = requireVisible(id);
        boolean persist = canPersist(model);
        CompletableFuture<ModelTestResult> resultFuture = new CompletableFuture<>();
        AtomicReference<Future<?>> taskReference = new AtomicReference<>();
        try {
            Future<?> submitted = probeExecutor.submit(() -> executeWithDeadline(model, resultFuture,
                taskReference));
            taskReference.set(submitted);
        } catch (TaskRejectedException e) {
            log.error("model health probe rejected, code={}, modelId={}",
                "MODEL-HEALTH-QUEUE-FULL", id);
            return CompletableFuture.completedFuture(failedResult(ModelHealthErrorCategory.UNKNOWN,
                "模型健康探测任务繁忙，请稍后重试", null));
        }
        return resultFuture.thenApply(result -> persist ? persist(model, result, source) : result);
    }

    /** 只把候选值发给已校验的目标。验证失败不写现网健康记录，供应商响应也不进入审计。 */
    public ModelTestResult verifyCredential(AiModelConfig model, String candidate) {
        if (candidate == null || candidate.isBlank()) {
            throw new BizException(ResultCode.PARAM_MISSING, "新凭据不能为空");
        }
        Future<ModelTestResult> task;
        try {
            task = probeExecutor.submit(() -> executeProbe(model, truncateToMicros(LocalDateTime.now()), candidate));
        } catch (TaskRejectedException e) {
            throw new BizException(ResultCode.MODEL_TEST_FAILED, "验证服务繁忙，原凭据未变更，请稍后重试");
        }
        ModelTestResult result;
        try {
            result = task.get(probeTimeoutSeconds(), TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            task.cancel(true);
            throw new BizException(ResultCode.MODEL_TEST_TIMEOUT, "新凭据验证超时，原凭据未变更");
        } catch (InterruptedException e) {
            task.cancel(true);
            Thread.currentThread().interrupt();
            throw new BizException(ResultCode.MODEL_TEST_FAILED, "新凭据验证中断，原凭据未变更");
        } catch (ExecutionException e) {
            throw new BizException(ResultCode.MODEL_TEST_FAILED, "新凭据验证失败，原凭据未变更");
        }
        if (result.testStatus() != ConnectivityTestStatus.SUCCESS) {
            if (ModelHealthErrorCategory.TIMEOUT.name().equals(result.errorCategory())) {
                throw new BizException(ResultCode.MODEL_TEST_TIMEOUT, "新凭据验证超时，原凭据未变更");
            }
            String reason = ModelHealthErrorCategory.AUTH.name().equals(result.errorCategory())
                ? "请检查密钥和模型调用权限" : "请检查模型端点和服务状态";
            throw new BizException(ResultCode.MODEL_TEST_FAILED, "新凭据验证失败，原凭据未变更。" + reason);
        }
        return new ModelTestResult(result.testStatus(), result.testTime(), null,
            result.healthStatus(), null, result.latencyMs());
    }

    private long probeTimeoutSeconds() {
        return Math.max(MIN_TIMEOUT_SECONDS,
            Math.min(monitorProperties.getProbeTimeoutSeconds(), MAX_TIMEOUT_SECONDS));
    }

    /** 任务真正获得工作线程后才启动超时钟，排队时间不会误判为模型超时。 */
    private void executeWithDeadline(AiModelConfig model,
                                     CompletableFuture<ModelTestResult> resultFuture,
                                     AtomicReference<Future<?>> taskReference) {
        LocalDateTime probeStartedAt = truncateToMicros(LocalDateTime.now());
        long timeoutSeconds = probeTimeoutSeconds();
        ScheduledFuture<?> timeout = null;
        try {
            timeout = timeoutScheduler.schedule(() -> {
                if (resultFuture.complete(failedResult(ModelHealthErrorCategory.TIMEOUT,
                    "模型健康探测超时", null, probeStartedAt))) {
                    Future<?> running = taskReference.get();
                    if (running != null) {
                        running.cancel(true);
                    }
                }
            }, Instant.now().plusSeconds(timeoutSeconds));
            resultFuture.complete(executeProbe(model, probeStartedAt, null));
        } catch (Exception e) {
            log.error("model health probe failed, code={}, modelId={}",
                "MODEL-HEALTH-PROBE-FAILED", model.getId());
            ModelHealthErrorCategory category = classify(e.getMessage());
            resultFuture.complete(failedResult(category, "模型健康探测执行失败", null,
                probeStartedAt));
        } finally {
            if (timeout != null) {
                timeout.cancel(false);
            }
        }
    }

    public ModelHealthSnapshotVO getSnapshot(Long id) {
        return healthStore.get(requireVisible(id));
    }

    public List<ModelHealthEventVO> listEvents(Long id, Integer limit) {
        return healthStore.listEvents(requireVisible(id), limit);
    }

    public Map<Long, ModelHealthSnapshotVO> findSnapshots(Collection<AiModelConfig> models) {
        return healthStore.findByModels(models);
    }

    public ModelHealthSnapshotVO override(Long id, ModelHealthOverrideRequest request,
                                          Long operatorId, String operatorName) {
        AiModelConfig model = requireVisible(id);
        if (!canPersist(model)) {
            throw new BizException(ResultCode.FORBIDDEN, "共享模型健康状态只能由其归属控制面覆盖");
        }
        validateOverride(request, operatorId);
        return healthCoordinator.override(model, request, operatorId, operatorName).snapshot();
    }

    /** 清理到期覆盖并在同一事务登记需要的健康 overlay 发布任务。 */
    public int expireOverrides(int limit) {
        LocalDateTime now = LocalDateTime.now();
        List<AiModelConfig> models = healthStore.findExpiredOverrideModels(limit, now);
        int expired = 0;
        for (AiModelConfig model : models) {
            ModelHealthStore.RecordResult result = TenantContext.callWith(model.getTenantId(),
                () -> healthCoordinator.expireOverride(model, now));
            if (result.applied()) {
                expired++;
            }
        }
        return expired;
    }

    private ModelTestResult executeProbe(AiModelConfig model, LocalDateTime probeStartedAt, String candidate) {
        long started = System.nanoTime();
        String secretValue = null;
        try {
            // 在读取凭据之前先拦截危险端点；Prober 建连时还会用同一策略固定 DNS 解析结果。
            endpointPolicy.validateAndNormalizeBaseUrl(model.getBaseUrl());
            secretValue = candidate != null ? candidate : secretRefService.resolvePlaintext(model);
            ModelTestResult raw = modelFactory.testConnectivity(
                model.getProtocolAdapter() == null ? model.getProvider() : model.getProtocolAdapter(),
                model.getBaseUrl(), secretValue, model.getModel());
            long latency = elapsedMillis(started);
            String message = sanitize(raw.message(), secretValue);
            if (raw.testStatus() == ConnectivityTestStatus.SUCCESS) {
                return new ModelTestResult(raw.testStatus(), probeStartedAt, message,
                    ModelHealthStatus.HEALTHY.name(), null, latency);
            }
            ModelHealthErrorCategory category = classify(message);
            return new ModelTestResult(raw.testStatus(), probeStartedAt, message,
                ModelHealthStatus.DEGRADED.name(), category.name(), latency);
        } catch (HttpTargetForbiddenException e) {
            return failedResult(ModelHealthErrorCategory.CONTRACT,
                "模型端点被出网安全策略拒绝", elapsedMillis(started), probeStartedAt);
        } catch (Exception e) {
            ModelHealthErrorCategory category = classify(e.getMessage());
            String message = category == ModelHealthErrorCategory.AUTH
                ? "模型凭据不可用" : "模型健康探测执行失败";
            return failedResult(category, sanitize(message, secretValue), elapsedMillis(started),
                probeStartedAt);
        }
    }

    /** 与凭据切换同事务写入。调用方随后统一发布完整配置，无需再单独发布健康变化。 */
    public void recordRotation(AiModelConfig model, ModelTestResult verified) {
        LocalDateTime switchedAt = truncateToMicros(LocalDateTime.now());
        ModelTestResult result = new ModelTestResult(verified.testStatus(), switchedAt, null,
            verified.healthStatus(), null, verified.latencyMs());
        healthStore.record(model, result, ModelProbeSource.ROTATION);
        model.setTestStatus(result.testStatus());
        model.setTestTime(switchedAt);
    }

    private ModelTestResult persist(AiModelConfig model, ModelTestResult result, ModelProbeSource source) {
        ModelHealthStore.RecordResult recorded = healthCoordinator.record(model, result, source);
        ModelHealthSnapshotVO snapshot = recorded.snapshot();
        if (recorded.applied()) {
            AiModelConfig compatibility = new AiModelConfig();
            compatibility.setId(model.getId());
            compatibility.setTestStatus(result.testStatus());
            compatibility.setTestTime(result.testTime());
            // 异步线程不继承请求 TenantContext；ID 已由可见性检查锁定，显式内部边界只更新兼容列。
            CrossTenantOperations.run(() -> modelConfigMapper.updateById(compatibility));
        }
        return new ModelTestResult(result.testStatus(), result.testTime(), result.message(),
            snapshot.healthStatus(), result.errorCategory(), result.latencyMs());
    }

    private AiModelConfig requireVisible(Long id) {
        AiModelConfig model = modelConfigAccess.findVisibleAnyStateById(id);
        if (model == null) {
            throw new BizException(ResultCode.RESOURCE_NOT_FOUND, "模型配置不存在: " + id);
        }
        return model;
    }

    private boolean canPersist(AiModelConfig model) {
        if (!tenantProperties.isEnabled()) {
            return true;
        }
        String tenant = TenantContext.require();
        return TenantContext.sameTenant(tenant, model.getTenantId());
    }

    private void validateOverride(ModelHealthOverrideRequest request, Long operatorId) {
        if (request == null || request.mode() == null || operatorId == null) {
            throw new BizException(ResultCode.PARAM_INVALID, "健康路由覆盖参数或操作人缺失");
        }
        LocalDateTime now = LocalDateTime.now();
        if (request.mode() == com.richard.fyoung.customeradmin.aiconfig.model.domain.ModelHealthOverrideMode.AUTO) {
            if (request.expiresAt() != null) {
                throw new BizException(ResultCode.PARAM_INVALID, "清除健康覆盖时不能设置到期时间");
            }
            return;
        }
        LocalDateTime latest = now.plusHours(Math.max(1, monitorProperties.getMaxOverrideHours()));
        if (request.expiresAt() == null || !request.expiresAt().isAfter(now)
            || request.expiresAt().isAfter(latest)) {
            throw new BizException(ResultCode.PARAM_INVALID,
                "强制健康覆盖必须设置未来且不超过最大时长的到期时间");
        }
    }

    private ModelTestResult failedResult(ModelHealthErrorCategory category, String message, Long latency) {
        return failedResult(category, message, latency, truncateToMicros(LocalDateTime.now()));
    }

    private ModelTestResult failedResult(ModelHealthErrorCategory category, String message, Long latency,
                                         LocalDateTime probeStartedAt) {
        return new ModelTestResult(ConnectivityTestStatus.FAILED, probeStartedAt, message,
            ModelHealthStatus.DEGRADED.name(), category.name(), latency);
    }

    private LocalDateTime truncateToMicros(LocalDateTime time) {
        return time.withNano(time.getNano() / 1000 * 1000);
    }

    private ModelHealthErrorCategory classify(String message) {
        String normalized = message == null ? "" : message.toLowerCase();
        if (containsAny(normalized, "401", "403", "unauthorized", "api key", "credential", "鉴权", "认证", "凭据")) {
            return ModelHealthErrorCategory.AUTH;
        }
        if (containsAny(normalized, "429", "rate limit", "quota", "限流", "额度")) {
            return ModelHealthErrorCategory.RATE_LIMIT;
        }
        if (containsAny(normalized, "timeout", "timed out", "超时")) {
            return ModelHealthErrorCategory.TIMEOUT;
        }
        if (containsAny(normalized, "400", "404", "contract", "protocol", "schema", "协议", "格式")) {
            return ModelHealthErrorCategory.CONTRACT;
        }
        return ModelHealthErrorCategory.UNKNOWN;
    }

    private boolean containsAny(String text, String... candidates) {
        for (String candidate : candidates) {
            if (text.contains(candidate)) {
                return true;
            }
        }
        return false;
    }

    private String sanitize(String message, String secretValue) {
        if (message == null) {
            return null;
        }
        String sanitized = secretValue == null || secretValue.isEmpty()
            ? message : message.replace(secretValue, "[redacted]");
        return sanitized.length() <= MAX_MESSAGE_LENGTH
            ? sanitized : sanitized.substring(0, MAX_MESSAGE_LENGTH);
    }

    private long elapsedMillis(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }

}
