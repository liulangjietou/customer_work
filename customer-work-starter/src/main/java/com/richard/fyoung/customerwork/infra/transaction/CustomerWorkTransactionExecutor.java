package com.richard.fyoung.customerwork.infra.transaction;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.function.Supplier;

/**
 * customer-work 业务事务执行器：让领域服务不直接依赖 Spring 事务 API。
 *
 * <p>内存模式使用 {@link #DIRECT}；JDBC 模式由持久化配置提供基于同一数据源的事务实现。</p>
 * @author owlzhangfq@gmail.com
 */
@FunctionalInterface
public interface CustomerWorkTransactionExecutor {

    /** 无事务直通实现，供内存存储与离线测试使用。 */
    CustomerWorkTransactionExecutor DIRECT = Supplier::get;

    /** 实现层事务入口。 */
    Object executeUnchecked(Supplier<?> action);

    /** 在一个事务边界内执行并返回结果。 */
    @SuppressWarnings("unchecked")
    default <T> T execute(Supplier<T> action) {
        return (T) executeUnchecked(action);
    }

    /**
     * 当前事务提交后再执行；没有进行中的事务时立即执行。
     *
     * <p>通知类动作必须放在这里：事务内发出的提醒，在回滚后指向一张不存在的单据。</p>
     */
    default void afterCommit(Runnable action) {
        if (!TransactionSynchronizationManager.isActualTransactionActive()
            || !TransactionSynchronizationManager.isSynchronizationActive()) {
            action.run();
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }
}
