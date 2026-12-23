package com.richard.fyoung.customeradmin.tenant.offboarding.service;

import com.richard.fyoung.customeradmin.billing.config.BillingSettlementProperties;
import com.richard.fyoung.customeradmin.billing.gateway.CustomerUsageFactGatewayProvider;
import com.richard.fyoung.customeradmin.billing.mapper.CwTenantUsageDailyMapper;
import com.richard.fyoung.customerwork.safety.tenant.CrossTenantOperations;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;

/** 擦除会删除账单的来源数据，因此最后一个有模型调用的自然日必须已经归集。 */
@Component
public class TenantBillingSettlementGuard {

    private final boolean aggregationEnabled;
    private final CwTenantUsageDailyMapper usageMapper;
    private final CustomerUsageFactGatewayProvider sourceProvider;
    private final BillingSettlementProperties settlementProperties;

    public TenantBillingSettlementGuard(
        @Value("${admin.billing.aggregation.enabled:false}") boolean aggregationEnabled,
        CwTenantUsageDailyMapper usageMapper, CustomerUsageFactGatewayProvider sourceProvider,
        BillingSettlementProperties settlementProperties) {
        this.aggregationEnabled = aggregationEnabled;
        this.usageMapper = usageMapper;
        this.sourceProvider = sourceProvider;
        this.settlementProperties = settlementProperties;
    }

    /** @return 尚未归集的自然日；已结清、没有调用或平台未启用归集时为空 */
    public LocalDate unsettledDate(String tenantId) {
        if (!aggregationEnabled) {
            return null;
        }
        return CrossTenantOperations.execute(() -> {
            Long lastCallMs = sourceProvider.get().mapper().lastModelCallAt(tenantId);
            if (lastCallMs == null) {
                return null;
            }
            LocalDate lastDate = Instant.ofEpochMilli(lastCallMs).atZone(settlementProperties.zone()).toLocalDate();
            return usageMapper.countByTenantAndDate(tenantId, lastDate) > 0 ? null : lastDate;
        });
    }
}
