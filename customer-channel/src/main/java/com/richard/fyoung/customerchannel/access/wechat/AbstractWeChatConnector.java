package com.richard.fyoung.customerchannel.access.wechat;

import com.richard.fyoung.customerchannel.access.ChannelAccessConstants;
import com.richard.fyoung.customerchannel.access.ChannelMessagePipeline;
import com.richard.fyoung.customerchannel.access.model.ChannelImage;
import com.richard.fyoung.customerchannel.access.model.ChannelInboundMessage;
import com.richard.fyoung.customerchannel.access.model.ChannelRobot;
import com.richard.fyoung.customerchannel.access.spi.ChannelImageSource;
import com.richard.fyoung.customerchannel.access.spi.ImChannelConnector;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

/**
 * 公众号与企业微信连接器的共同部分：两者都是平台把消息推到 {@link WeChatCallbackController}，
 * 回复再经平台接口主动下发。
 *
 * <p>不持有长连接，start/stop 只做注册表登记。</p>
 * @author owlzhangfq@gmail.com
 */
public abstract class AbstractWeChatConnector implements ImChannelConnector {

    private static final Logger log = LoggerFactory.getLogger(AbstractWeChatConnector.class);

    protected final ChannelRobot robot;
    private final ChannelMessagePipeline pipeline;
    private final WeChatConnectorRegistry registry;
    private final WeChatApiClient apiClient;

    private volatile boolean running;

    protected AbstractWeChatConnector(ChannelRobot robot, ChannelMessagePipeline pipeline,
                                      WeChatConnectorRegistry registry, WeChatApiClient apiClient) {
        this.robot = robot;
        this.pipeline = pipeline;
        this.registry = registry;
        this.apiClient = apiClient;
    }

    /** 回调加解密模式。 */
    public abstract String callbackMode();

    /** 密文尾部携带的接收方标识：公众号为 AppID，企业微信为 CorpID。 */
    public abstract String receiveId();

    /** 把智能体的回复发给用户。 */
    protected abstract void reply(String externalUserId, String replyText);

    @Override
    public void start() {
        registry.register(robot.getAppKey(), this);
        running = true;
        // 预热失败只记日志，不影响连接器可用（首条消息回复时会自然重试）
        try {
            apiClient.prewarm(robot.getAppKey(), robot.getAppSecret());
        } catch (Exception e) {
            log.error("wechat access_token prewarm failed, code={}, channelType={}, appKey={}",
                ChannelAccessConstants.CODE_WECHAT_TOKEN_FAIL, channelType(), robot.getAppKey(), e);
        }
    }

    @Override
    public void stop() {
        running = false;
        registry.unregister(robot.getAppKey(), this);
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    /** 回调 Token（后台机器人的 robotCode 字段），参与验签。 */
    public String callbackToken() {
        return robot.getRobotCode();
    }

    /** 安全模式 EncodingAESKey。 */
    public String encodingAesKey() {
        return robot.getEncodingAesKey();
    }

    /**
     * 分发一条已完成验签与幂等的入站消息，立即返回。
     *
     * <p>事件通知（关注、进入应用、菜单点击等）不是用户说的话，不回复：
     * 企业微信用户每次打开应用都会触发一次进入事件，回「不支持」只会打扰。</p>
     */
    public void dispatch(WeChatXmlMessage message) {
        if (message.isEvent()) {
            return;
        }
        String userId = message.getFromUserName();
        ChannelInboundMessage inbound = new ChannelInboundMessage(
            channelType(), robot.getAppKey(), robot.getAgentCode(), robot.getSessionMode(), userId,
            message.isText(), message.getContent(), imageSource(message));
        pipeline.submit(inbound, replyText -> reply(userId, replyText));
    }

    private ChannelImageSource imageSource(WeChatXmlMessage message) {
        String mediaId = message.getMediaId();
        if (!message.isImage() || !StringUtils.hasText(mediaId)) {
            return null;
        }
        return () -> ChannelImage.of(
            apiClient.downloadMedia(robot.getAppKey(), robot.getAppSecret(), mediaId));
    }
}
