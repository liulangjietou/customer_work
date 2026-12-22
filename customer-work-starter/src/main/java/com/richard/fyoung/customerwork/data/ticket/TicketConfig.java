package com.richard.fyoung.customerwork.data.ticket;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customerwork.core.constant.StoreModes;
import com.richard.fyoung.customerwork.core.runtime.SchedulerLease;
import com.richard.fyoung.customerwork.data.outbox.OutboxHandler;
import com.richard.fyoung.customerwork.data.outbox.OutboxService;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.infra.transaction.CustomerWorkTransactionExecutor;
import com.richard.fyoung.customerwork.data.ticket.mapper.TicketEventMapper;
import com.richard.fyoung.customerwork.data.ticket.mapper.TicketMapper;
import io.micrometer.core.instrument.MeterRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * 工单域装配：按 {@code customer-work.ticket.store-mode} 选择存储实现，并装配服务与 SLA 巡检器。
 *
 * <p>默认 {@code memory}（进程内，离线可测）；{@code jdbc} 落地为 {@link MybatisTicketStore}，
 * Mapper 由独立的 {@code CustomerWorkPersistenceConfig}（MyBatis-Plus 环境）统一装配，此处经
 * {@link ObjectProvider} 惰性取用。三个 Bean 均 {@code @ConditionalOnMissingBean}，下游声明同类型
 * Bean 即可整体覆盖。</p>
 * @author owlzhangfq@gmail.com
 */
@Configuration
public class TicketConfig {

    private static final Logger log = LoggerFactory.getLogger(TicketConfig.class);

    @Bean
    @ConditionalOnMissingBean(TicketStore.class)
    public TicketStore ticketStore(CustomerWorkProperties properties,
                                   ObjectProvider<TicketMapper> ticketMapperProvider,
                                   ObjectProvider<TicketEventMapper> ticketEventMapperProvider) {
        String mode = properties.getTicket().getStoreMode();
        if (StoreModes.isJdbc(mode)) {
            log.info("ticket store: jdbc (MyBatis-Plus 实现, table=cw_ticket/cw_ticket_event)");
            return new MybatisTicketStore(ticketMapperProvider.getObject(), ticketEventMapperProvider.getObject());
        }
        log.info("ticket store: memory (进程内，重启不保留，生产建议 store-mode=jdbc)");
        return new InMemoryTicketStore();
    }

    @Bean
    @ConditionalOnMissingBean(TicketEventPublisher.class)
    public TicketEventPublisher ticketEventPublisher(CustomerWorkProperties properties,
                                                      ObjectProvider<TicketEventListener> listenerProvider,
                                                      OutboxService outboxService,
                                                      ObjectProvider<ObjectMapper> objectMapperProvider) {
        if (StoreModes.isJdbc(properties.getTicket().getStoreMode())) {
            log.info("ticket event publisher: database outbox");
            return new OutboxTicketEventPublisher(outboxService,
                objectMapperProvider.getIfAvailable(ObjectMapper::new));
        }
        log.info("ticket event publisher: immediate listeners");
        return new ImmediateTicketEventPublisher(listenerProvider);
    }

    @Bean
    @ConditionalOnMissingBean(name = "ticketEventOutboxHandler")
    public OutboxHandler ticketEventOutboxHandler(ObjectProvider<ObjectMapper> objectMapperProvider,
                                                  ObjectProvider<TicketEventListener> listenerProvider) {
        return new TicketEventOutboxHandler(objectMapperProvider.getIfAvailable(ObjectMapper::new),
            listenerProvider);
    }

    @Bean
    @ConditionalOnMissingBean(TicketService.class)
    public TicketService ticketService(TicketStore ticketStore,
                                       TicketEventPublisher eventPublisher,
                                       ObjectProvider<CustomerWorkTransactionExecutor> transactionProvider) {
        return new TicketService(ticketStore, eventPublisher,
            transactionProvider.getIfAvailable(() -> CustomerWorkTransactionExecutor.DIRECT));
    }

    @Bean
    @ConditionalOnMissingBean(TicketSlaScheduler.class)
    public TicketSlaScheduler ticketSlaScheduler(CustomerWorkProperties properties, TicketService ticketService,
                                                 ObjectProvider<SchedulerLease> schedulerLeaseProvider,
                                                 ObjectProvider<MeterRegistry> meterRegistryProvider) {
        return new TicketSlaScheduler(properties, ticketService,
            schedulerLeaseProvider.getIfAvailable(), meterRegistryProvider.getIfAvailable());
    }
}
