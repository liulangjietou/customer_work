package com.richard.fyoung.customerchannel.access;

import com.richard.fyoung.customerchannel.access.dingtalk.DingTalkStreamConnectorFactory;
import com.richard.fyoung.customerchannel.access.spi.ImChannelConnectorFactory;
import com.richard.fyoung.customerchannel.access.wechat.WeChatApiClient;
import com.richard.fyoung.customerchannel.access.wechat.WeChatConnectorFactory;
import com.richard.fyoung.customerchannel.access.wechat.WeChatConnectorRegistry;
import com.richard.fyoung.customerchannel.access.wechat.WeChatPlatform;
import com.richard.fyoung.customerchannel.access.wechat.InMemoryWeChatReplayGuard;
import com.richard.fyoung.customerchannel.access.wechat.RedisWeChatReplayGuard;
import com.richard.fyoung.customerchannel.access.wechat.WeChatReplayGuard;
import com.richard.fyoung.customerchannel.access.wecom.WeComConnectorFactory;
import com.richard.fyoung.customerwork.infra.lock.DistributedLockConfig;
import org.redisson.api.RedissonClient;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.util.List;

/**
 * 渠道接入层装配。仅当 {@code customer-channel.access.enabled=true} 时整层生效；
 * 默认关闭 → 零 Bean，不影响宿主启动，也与旧的钉钉演示（DingTalkChannelConfigurer）互不干扰。
 *
 * @author owlzhangfq@gmail.com
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ChannelAccessProperties.class)
@org.springframework.boot.autoconfigure.condition.ConditionalOnProperty(
    prefix = "customer-channel.access", name = "enabled", havingValue = "true")
public class ChannelAccessConfiguration {

    @Bean
    public AdminOpenApiClient adminOpenApiClient(ChannelAccessProperties properties) {
        return new AdminOpenApiClient(properties.getAdminBaseUrl(), properties.getAdminToken());
    }

    @Bean
    public ChannelMessagePipeline channelMessagePipeline(AdminOpenApiClient adminOpenApiClient,
                                                         ChannelAccessProperties properties) {
        return new ChannelMessagePipeline(adminOpenApiClient, properties);
    }

    /** 钉钉连接器工厂。新增渠道 = 再注册一个工厂 Bean。 */
    @Bean
    public DingTalkStreamConnectorFactory dingTalkStreamConnectorFactory(ChannelMessagePipeline pipeline) {
        return new DingTalkStreamConnectorFactory(pipeline);
    }

    // ===== 微信公众号与企业微信（入站回调 + 主动下发）=====

    /** AppKey → 连接器注册表，供 WeChatCallbackController 与工厂共享。 */
    @Bean
    public WeChatConnectorRegistry weChatConnectorRegistry() {
        return new WeChatConnectorRegistry();
    }

    /** 生产默认用 Redis 原子占位，确保多实例回调只执行一次。 */
    @Bean(destroyMethod = "shutdown")
    @ConditionalOnProperty(prefix = "customer-channel.access.wechat", name = "replay-store",
        havingValue = "redis", matchIfMissing = true)
    public RedissonClient weChatReplayRedissonClient(ChannelAccessProperties properties) {
        return DistributedLockConfig.buildRedissonClient(properties.getWechat().getRedis());
    }

    @Bean
    @ConditionalOnProperty(prefix = "customer-channel.access.wechat", name = "replay-store",
        havingValue = "redis", matchIfMissing = true)
    public WeChatReplayGuard redisWeChatReplayGuard(RedissonClient weChatReplayRedissonClient,
                                                    ChannelAccessProperties properties) {
        return new RedisWeChatReplayGuard(weChatReplayRedissonClient, properties.getWechat().getKeyPrefix());
    }

    /** 仅单实例测试/开发使用；生产多副本必须保持默认 redis。 */
    @Bean
    @ConditionalOnProperty(prefix = "customer-channel.access.wechat", name = "replay-store",
        havingValue = "memory")
    public WeChatReplayGuard inMemoryWeChatReplayGuard(ChannelAccessProperties properties) {
        return new InMemoryWeChatReplayGuard(properties.getWechat().getMemoryMaxEntries());
    }

    /** 微信公众号连接器工厂。 */
    @Bean
    public WeChatConnectorFactory weChatConnectorFactory(ChannelMessagePipeline pipeline,
                                                         WeChatConnectorRegistry registry) {
        return new WeChatConnectorFactory(pipeline, registry, new WeChatApiClient(WeChatPlatform.OFFICIAL_ACCOUNT));
    }

    /** 企业微信自建应用连接器工厂。 */
    @Bean
    public WeComConnectorFactory weComConnectorFactory(ChannelMessagePipeline pipeline,
                                                       WeChatConnectorRegistry registry) {
        return new WeComConnectorFactory(pipeline, registry, new WeChatApiClient(WeChatPlatform.WECOM));
    }

    @Bean
    public ChannelAccessManager channelAccessManager(List<ImChannelConnectorFactory> factories,
                                                     AdminOpenApiClient adminOpenApiClient,
                                                     ChannelAccessProperties properties) {
        return new ChannelAccessManager(factories, adminOpenApiClient, properties);
    }
}
