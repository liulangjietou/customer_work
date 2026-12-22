package com.richard.fyoung.customerchannel.access.wechat;

import com.richard.fyoung.customerchannel.access.ChannelAccessConstants;
import com.richard.fyoung.customerchannel.access.ChannelMessagePipeline;
import com.richard.fyoung.customerchannel.access.model.ChannelRobot;

/**
 * 微信公众号连接器：externalUserId 为用户 openid，回复降级为纯文本后经客服消息接口下发。
 * @author owlzhangfq@gmail.com
 */
public class WeChatChannelConnector extends AbstractWeChatConnector {

    private final WeChatCustomerMessageSender messageSender;

    public WeChatChannelConnector(ChannelRobot robot, ChannelMessagePipeline pipeline,
                                  WeChatConnectorRegistry registry, WeChatApiClient apiClient,
                                  WeChatCustomerMessageSender messageSender) {
        super(robot, pipeline, registry, apiClient);
        this.messageSender = messageSender;
    }

    @Override
    public String channelType() {
        return ChannelAccessConstants.CHANNEL_TYPE_WECHAT;
    }

    /** 旧配置空值按明文模式兼容。 */
    @Override
    public String callbackMode() {
        return robot.getCallbackMode();
    }

    @Override
    public String receiveId() {
        return robot.getAppKey();
    }

    @Override
    protected void reply(String openId, String replyText) {
        messageSender.send(robot.getAppKey(), robot.getAppSecret(), openId, WeChatTextFormatter.format(replyText));
    }
}
