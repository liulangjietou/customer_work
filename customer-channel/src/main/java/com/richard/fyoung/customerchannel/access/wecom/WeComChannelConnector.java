package com.richard.fyoung.customerchannel.access.wecom;

import com.richard.fyoung.customerchannel.access.ChannelAccessConstants;
import com.richard.fyoung.customerchannel.access.ChannelMessagePipeline;
import com.richard.fyoung.customerchannel.access.model.ChannelRobot;
import com.richard.fyoung.customerchannel.access.wechat.AbstractWeChatConnector;
import com.richard.fyoung.customerchannel.access.wechat.WeChatApiClient;
import com.richard.fyoung.customerchannel.access.wechat.WeChatConnectorRegistry;
import com.richard.fyoung.customerchannel.access.wechat.WeChatTextFormatter;

/**
 * 企业微信自建应用连接器：externalUserId 为企业成员 UserID，回复经应用消息接口下发。
 *
 * <p>回复用纯文本而不是 markdown：企业微信的 markdown 消息在微信插件里看不到。</p>
 * @author owlzhangfq@gmail.com
 */
public class WeComChannelConnector extends AbstractWeChatConnector {

    private final WeComRobotKey key;
    private final WeComAppMessageSender messageSender;

    public WeComChannelConnector(ChannelRobot robot, ChannelMessagePipeline pipeline,
                                 WeChatConnectorRegistry registry, WeChatApiClient apiClient,
                                 WeComAppMessageSender messageSender) {
        super(robot, pipeline, registry, apiClient);
        this.key = WeComRobotKey.parse(robot.getAppKey());
        this.messageSender = messageSender;
    }

    @Override
    public String channelType() {
        return ChannelAccessConstants.CHANNEL_TYPE_WECOM;
    }

    /** 企业微信回调只有加密一种形式，不读配置，避免误配成明文后放过未加密的请求。 */
    @Override
    public String callbackMode() {
        return ChannelAccessConstants.WECHAT_CALLBACK_MODE_SAFE;
    }

    @Override
    public String receiveId() {
        return key.corpId();
    }

    @Override
    protected void reply(String userId, String replyText) {
        messageSender.send(robot.getAppKey(), robot.getAppSecret(), userId, WeChatTextFormatter.format(replyText));
    }
}
