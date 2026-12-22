package com.richard.fyoung.customerchannel.access.wechat;

import com.richard.fyoung.customerchannel.access.ChannelAccessConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 微信客服消息发送器（主动推送文本给用户）。
 *
 * <p>{@code POST /cgi-bin/message/custom/send?access_token=} body
 * {@code {"touser":openid,"msgtype":"text","text":{"content":...}}}。回调必须 5 秒内应答，故对话结果
 * 走这里异步推送（客服消息 48 小时窗口内可主动下发）。超长回复按 ~1000 字符分段多条发送；令牌失效由
 * {@link WeChatApiClient} 强刷一次重试；最终 errcode 非 0 记 error 日志。</p>
 * @author owlzhangfq@gmail.com
 */
public class WeChatCustomerMessageSender {

    private static final Logger log = LoggerFactory.getLogger(WeChatCustomerMessageSender.class);

    private final WeChatApiClient apiClient;

    public WeChatCustomerMessageSender(WeChatApiClient apiClient) {
        this.apiClient = apiClient;
    }

    /**
     * 发送文本客服消息（超长自动分段多条）。
     *
     * @param appId   公众号 AppID
     * @param secret  公众号 AppSecret
     * @param openId  接收用户 openid
     * @param content 文本内容（已降级为纯文本）
     */
    public void send(String appId, String secret, String openId, String content) {
        if (!StringUtils.hasText(content)) {
            return;
        }
        for (String segment : segments(content, ChannelAccessConstants.WECHAT_SEGMENT_MAX_CHARS)) {
            sendSegment(appId, secret, openId, segment);
        }
    }

    private void sendSegment(String appId, String secret, String openId, String segment) {
        try {
            int errcode = apiClient.post(appId, secret, ChannelAccessConstants.WECHAT_PATH_CUSTOM_SEND, Map.of(
                "touser", openId,
                "msgtype", ChannelAccessConstants.WECHAT_MSG_TYPE_TEXT,
                "text", Map.of("content", segment)));
            if (errcode != 0) {
                log.error("wechat custom message send failed, code={}, appId={}, errcode={}",
                    ChannelAccessConstants.CODE_WECHAT_SEND_FAIL, appId, errcode);
            }
        } catch (Exception e) {
            log.error("wechat custom message send error, code={}, appId={}",
                ChannelAccessConstants.CODE_WECHAT_SEND_FAIL, appId, e);
        }
    }

    /**
     * 按最大长度切分文本（按字符切，保证每段 ≤ max）。静态无副作用，便于单测。
     */
    public static List<String> segments(String content, int max) {
        List<String> result = new ArrayList<>();
        if (content == null || content.isEmpty()) {
            return result;
        }
        int limit = max <= 0 ? content.length() : max;
        for (int start = 0; start < content.length(); start += limit) {
            result.add(content.substring(start, Math.min(start + limit, content.length())));
        }
        return result;
    }
}
