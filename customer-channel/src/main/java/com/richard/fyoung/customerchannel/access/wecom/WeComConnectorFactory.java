package com.richard.fyoung.customerchannel.access.wecom;

import com.richard.fyoung.customerchannel.access.ChannelAccessConstants;
import com.richard.fyoung.customerchannel.access.ChannelMessagePipeline;
import com.richard.fyoung.customerchannel.access.model.ChannelRobot;
import com.richard.fyoung.customerchannel.access.spi.ImChannelConnector;
import com.richard.fyoung.customerchannel.access.spi.ImChannelConnectorFactory;
import com.richard.fyoung.customerchannel.access.wechat.WeChatApiClient;
import com.richard.fyoung.customerchannel.access.wechat.WeChatConnectorRegistry;

/**
 * 企业微信连接器工厂。令牌按机器人缓存在 {@link WeChatApiClient} 内，整个工厂共享一套。
 * @author owlzhangfq@gmail.com
 */
public class WeComConnectorFactory implements ImChannelConnectorFactory {

    private final ChannelMessagePipeline pipeline;
    private final WeChatConnectorRegistry registry;
    private final WeChatApiClient apiClient;
    private final WeComAppMessageSender messageSender;

    public WeComConnectorFactory(ChannelMessagePipeline pipeline, WeChatConnectorRegistry registry,
                                 WeChatApiClient apiClient) {
        this.pipeline = pipeline;
        this.registry = registry;
        this.apiClient = apiClient;
        this.messageSender = new WeComAppMessageSender(apiClient);
    }

    @Override
    public String channelType() {
        return ChannelAccessConstants.CHANNEL_TYPE_WECOM;
    }

    @Override
    public ImChannelConnector create(ChannelRobot robot) {
        return new WeComChannelConnector(robot, pipeline, registry, apiClient, messageSender);
    }
}
