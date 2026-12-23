package com.richard.fyoung.customerwork.infra.ws;

import com.richard.fyoung.customerwork.core.constant.StoreModes;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.infra.config.properties.DistributedProperties;
import io.micrometer.core.instrument.MeterRegistry;
import org.redisson.api.RedissonClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import com.richard.fyoung.customerwork.infra.counter.WindowCounter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Duration;

/**
 * 下行推送广播器装配：与限流计数、会话锁同一套「进程内默认 + Redis 可选」模式。
 *
 * @author owlzhangfq@gmail.com
 */
@Configuration
public class WsDownstreamBroadcasterConfig {

    private static final Logger log = LoggerFactory.getLogger(WsDownstreamBroadcasterConfig.class);

    @Bean
    @ConditionalOnMissingBean
    public WsDownstreamBroadcaster wsDownstreamBroadcaster(
            CustomerWorkProperties properties, ObjectProvider<RedissonClient> redissonProvider,
            ObjectProvider<MeterRegistry> meterRegistryProvider) {
        DistributedProperties cfg = properties.getDistributed();
        if (!StoreModes.isRedis(cfg.getWsDownstreamMode())) {
            return new NoOpWsDownstreamBroadcaster();
        }
        RedissonClient redisson = redissonProvider.getIfAvailable();
        if (redisson == null) {
            // 与限流计数同样的取舍：配了 redis 却没有客户端时让位给单副本行为而不是启动失败，
            // 下行推送是旁路能力，不该拖垮主链路的可启动性；配置没生效由 error 日志暴露
            log.error("ws-downstream-mode=redis but no RedissonClient available, "
                + "fallback to single-node behaviour, code={}", "WS-BROADCAST-CLIENT-MISSING");
            return new NoOpWsDownstreamBroadcaster();
        }
        return new RedissonWsDownstreamBroadcaster(redisson, cfg.getWsDownstreamTopic(),
            meterRegistryProvider.getIfAvailable(), Duration.ofSeconds(cfg.getWsDownstreamRecoverySeconds()));
    }

    /**
     * 入站消息去重器。
     *
     * <p>窗口配 {@code <= 0} 时给一个窗口为 1 秒的实例而不是不装配——
     * 让调用方永远拿得到一个可用对象，省掉一处 null 判断；
     * 1 秒窗口在效果上等同于「几乎不去重」。</p>
     */
    @Bean
    @ConditionalOnMissingBean
    public InboundMessageDeduplicator inboundMessageDeduplicator(
            WindowCounter windowCounter, CustomerWorkProperties properties) {
        int window = properties.getDistributed().getWsInboundDedupWindowSeconds();
        return new InboundMessageDeduplicator(windowCounter, window > 0 ? window : 1);
    }
}
