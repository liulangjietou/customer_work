package com.richard.fyoung.customerchannel.access.wecom;

import com.richard.fyoung.customerchannel.access.ChannelAccessConstants;
import com.richard.fyoung.customerchannel.access.wechat.WeChatApiClient;
import com.richard.fyoung.customerchannel.access.wechat.WeChatCustomerMessageSender;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

import java.util.Map;

/**
 * 企业微信应用消息发送器。单条文本上限按字节计，超长时分段发送。
 * @author owlzhangfq@gmail.com
 */
public class WeComAppMessageSender {

    private static final Logger log = LoggerFactory.getLogger(WeComAppMessageSender.class);

    private final WeChatApiClient apiClient;

    public WeComAppMessageSender(WeChatApiClient apiClient) {
        this.apiClient = apiClient;
    }

    public void send(String appKey, String secret, String userId, String content) {
        if (!StringUtils.hasText(content)) {
            return;
        }
        int agentId = WeComRobotKey.parse(appKey).agentId();
        for (String segment : WeChatCustomerMessageSender.segments(
            content, ChannelAccessConstants.WECOM_SEGMENT_MAX_CHARS)) {
            sendSegment(appKey, secret, Map.of(
                "touser", userId,
                "msgtype", ChannelAccessConstants.WECHAT_MSG_TYPE_TEXT,
                "agentid", agentId,
                "text", Map.of("content", segment)));
        }
    }

    private void sendSegment(String appKey, String secret, Map<String, Object> payload) {
        try {
            int errcode = apiClient.post(appKey, secret, ChannelAccessConstants.WECOM_PATH_MESSAGE_SEND, payload);
            if (errcode != 0) {
                log.error("wecom app message send failed, code={}, appKey={}, errcode={}",
                    ChannelAccessConstants.CODE_WECOM_SEND_FAIL, appKey, errcode);
            }
        } catch (Exception e) {
            log.error("wecom app message send error, code={}, appKey={}",
                ChannelAccessConstants.CODE_WECOM_SEND_FAIL, appKey, e);
        }
    }
}
