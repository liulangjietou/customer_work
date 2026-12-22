package com.richard.fyoung.customeradmin.aiconfig.mcp.service;

import com.richard.fyoung.customeradmin.aiconfig.mcp.dto.McpContractSnapshotVO;
import com.richard.fyoung.customeradmin.aiconfig.mcp.entity.AiMcp;
import com.richard.fyoung.customeradmin.aiconfig.mcp.mapper.AiMcpMapper;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import com.richard.fyoung.customerwork.tool.mcp.contract.McpDriftSeverity;
import com.richard.fyoung.customerwork.tool.mcp.contract.McpToolChange;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class McpContractMonitorTest {

    private final AiMcpMapper mapper = mock(AiMcpMapper.class);
    private final McpContractService contracts = mock(McpContractService.class);
    private final MeterRegistry registry = new SimpleMeterRegistry();
    private final McpContractMonitor monitor = new McpContractMonitor(new McpContractMonitorProperties(), mapper,
        contracts, new StaticListableBeanFactory(Map.of("registry", registry)).getBeanProvider(MeterRegistry.class));

    @Test
    void disabledByDefault_shouldNotConnectToAnyMcp() {
        monitor.start();
        monitor.destroy();

        verifyNoInteractions(mapper, contracts);
    }

    @Test
    void enabled_shouldRegisterZeroCountersSoTheFirstDriftIsAlertable() {
        McpContractMonitorProperties enabled = new McpContractMonitorProperties();
        enabled.setEnabled(true);
        McpContractMonitor started = new McpContractMonitor(enabled, mapper, contracts,
            new StaticListableBeanFactory(Map.of("registry", registry)).getBeanProvider(MeterRegistry.class));
        started.start();
        started.destroy();

        assertEquals(0, registry.get(McpContractMonitor.DRIFT_METRIC)
            .tag("severity", McpDriftSeverity.BREAKING.name()).counter().count());
    }

    @Test
    void eachMcpIsCheckedInItsOwnTenant_andOneFailureDoesNotStopTheRest() {
        when(mapper.selectAllEnabledIds()).thenReturn(List.of(mcp(1L, "tenant-a"), mcp(2L, "tenant-b")));
        when(contracts.captureIfChanged(anyLong())).thenAnswer(invocation -> {
            boolean first = Long.valueOf(1L).equals(invocation.getArgument(0));
            assertEquals(first ? "tenant-a" : "tenant-b", TenantContext.get());
            return first ? CompletableFuture.failedFuture(new IllegalStateException("unreachable"))
                : CompletableFuture.completedFuture(Optional.of(breakingSnapshot()));
        });

        monitor.checkAll();

        assertEquals(1, registry.counter(McpContractMonitor.DRIFT_METRIC,
            "severity", McpDriftSeverity.BREAKING.name()).count());
        assertNull(TenantContext.get());
    }

    private static McpContractSnapshotVO breakingSnapshot() {
        return new McpContractSnapshotVO(9L, "hash", 0, McpDriftSeverity.BREAKING.name(),
            List.of(mock(McpToolChange.class)), null);
    }

    private static AiMcp mcp(Long id, String tenant) {
        AiMcp mcp = new AiMcp();
        mcp.setId(id);
        mcp.setTenantId(tenant);
        return mcp;
    }
}
