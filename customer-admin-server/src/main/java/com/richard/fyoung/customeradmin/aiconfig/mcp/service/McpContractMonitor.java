package com.richard.fyoung.customeradmin.aiconfig.mcp.service;

import com.richard.fyoung.customeradmin.aiconfig.mcp.entity.AiMcp;
import com.richard.fyoung.customeradmin.aiconfig.mcp.mapper.AiMcpMapper;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import com.richard.fyoung.customerwork.tool.mcp.contract.McpDriftSeverity;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;

/**
 * MCP 工具契约定时检测。
 *
 * <p>远端改了工具参数不会通知我们，只表现为智能体调用开始失败。发现变化时留下快照并计入
 * {@value #DRIFT_METRIC}，供告警使用。</p>
 * @author owlzhangfq@gmail.com
 */
@Component
public class McpContractMonitor implements DisposableBean {

    static final String DRIFT_METRIC = "customerwork.mcp.contract.drift";

    private static final Logger log = LoggerFactory.getLogger(McpContractMonitor.class);
    private static final long MIN_INTERVAL_MINUTES = 10L;

    private final McpContractMonitorProperties properties;
    private final AiMcpMapper mcpMapper;
    private final McpContractService contractService;
    private final MeterRegistry meterRegistry;
    private ThreadPoolTaskScheduler scheduler;

    public McpContractMonitor(McpContractMonitorProperties properties, AiMcpMapper mcpMapper,
                              McpContractService contractService,
                              ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this.properties = properties;
        this.mcpMapper = mcpMapper;
        this.contractService = contractService;
        this.meterRegistry = meterRegistryProvider.getIfAvailable();
    }

    @PostConstruct
    public void start() {
        if (!properties.isEnabled()) {
            return;
        }
        registerDriftCounters();
        Duration interval = Duration.ofMinutes(Math.max(MIN_INTERVAL_MINUTES, properties.getIntervalMinutes()));
        scheduler = new ThreadPoolTaskScheduler();
        scheduler.setPoolSize(1);
        scheduler.setThreadNamePrefix("mcp-contract-monitor-");
        scheduler.initialize();
        // 首轮延后一个最小间隔，避免与应用启动抢资源
        scheduler.scheduleWithFixedDelay(this::checkAll,
            Instant.now().plus(Duration.ofMinutes(MIN_INTERVAL_MINUTES)), interval);
        log.info("mcp contract monitor started, intervalMinutes={}", interval.toMinutes());
    }

    /** 先以 0 注册：漂移很少发生，首次出现才注册的话，按增量计算的告警看不到这第一次。 */
    private void registerDriftCounters() {
        if (meterRegistry == null) {
            return;
        }
        meterRegistry.counter(DRIFT_METRIC, "severity", McpDriftSeverity.BREAKING.name());
        meterRegistry.counter(DRIFT_METRIC, "severity", McpDriftSeverity.COMPATIBLE.name());
    }

    void checkAll() {
        try {
            // 逐个检测：并发会同时拉起一批 stdio 子进程
            for (AiMcp mcp : mcpMapper.selectAllEnabledIds()) {
                TenantContext.runWith(mcp.getTenantId(), () -> check(mcp.getId()));
            }
        } catch (Exception e) {
            log.error("mcp contract monitor scan failed, code={}", "MCP-CONTRACT-SCAN-FAIL", e);
        }
    }

    private void check(Long mcpId) {
        try {
            contractService.captureIfChanged(mcpId).join().ifPresent(snapshot -> {
                if (meterRegistry != null && !snapshot.changes().isEmpty()) {
                    meterRegistry.counter(DRIFT_METRIC, "severity", snapshot.driftSeverity()).increment();
                }
            });
        } catch (Exception e) {
            log.error("mcp contract check failed, code={}, mcpId={}", "MCP-CONTRACT-CHECK-FAIL", mcpId, e);
        }
    }

    @Override
    public void destroy() {
        if (scheduler != null) {
            scheduler.shutdown();
        }
    }
}
