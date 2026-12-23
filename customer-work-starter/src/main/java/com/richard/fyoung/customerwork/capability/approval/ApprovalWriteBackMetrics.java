package com.richard.fyoung.customerwork.capability.approval;

import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

import java.util.function.ToDoubleFunction;

/**
 * “款项已付出、业务单据未同步”的积压指标，供告警使用：积压持续存在说明自动补写一直失败，需要人工核对。
 * @author owlzhangfq@gmail.com
 */
@Component
public class ApprovalWriteBackMetrics {

    private static final Logger log = LoggerFactory.getLogger(ApprovalWriteBackMetrics.class);
    static final String METRIC_BACKLOG = "customerwork.approval.writeback.backlog";
    static final String METRIC_OLDEST_AGE = "customerwork.approval.writeback.oldest.age.seconds";

    private final ApprovalStore store;

    public ApprovalWriteBackMetrics(ApprovalStore store, ObjectProvider<MeterRegistry> meterRegistryProvider) {
        this.store = store;
        MeterRegistry registry = meterRegistryProvider.getIfAvailable();
        if (registry != null) {
            Gauge.builder(METRIC_BACKLOG, this, metrics -> metrics.read(WriteBackBacklog::count)).register(registry);
            Gauge.builder(METRIC_OLDEST_AGE, this, metrics -> metrics.read(ApprovalWriteBackMetrics::ageSeconds))
                .register(registry);
        }
    }

    private static double ageSeconds(WriteBackBacklog backlog) {
        return backlog.count() == 0 ? 0 : (System.currentTimeMillis() - backlog.oldestExecutedAtMs()) / 1000D;
    }

    /** 读不到时返回 NaN 而不是 0：0 会被看成没有积压。 */
    private double read(ToDoubleFunction<WriteBackBacklog> value) {
        try {
            return value.applyAsDouble(store.writeBackBacklog());
        } catch (Exception e) {
            log.error("approval write back backlog query failed, errorCode={}", "APPROVAL-WRITEBACK-METRIC-FAIL", e);
            return Double.NaN;
        }
    }
}
