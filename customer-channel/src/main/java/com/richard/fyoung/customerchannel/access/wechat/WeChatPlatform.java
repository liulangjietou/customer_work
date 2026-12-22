package com.richard.fyoung.customerchannel.access.wechat;

import com.richard.fyoung.customerchannel.access.ChannelAccessConstants;
import com.richard.fyoung.customerchannel.access.wecom.WeComRobotKey;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;

/**
 * 公众号与企业微信的接口差异：两者的回调协议、令牌机制和素材下载相同，只有地址与参数名不同。
 * @author owlzhangfq@gmail.com
 */
public enum WeChatPlatform {

    /** 微信公众号。 */
    OFFICIAL_ACCOUNT(ChannelAccessConstants.WECHAT_API_BASE_URL, ChannelAccessConstants.WECHAT_PATH_ACCESS_TOKEN) {
        @Override
        MultiValueMap<String, String> tokenQuery(String appKey, String secret) {
            MultiValueMap<String, String> query = new LinkedMultiValueMap<>();
            query.add("grant_type", "client_credential");
            query.add("appid", appKey);
            query.add("secret", secret);
            return query;
        }
    },

    /** 企业微信自建应用。 */
    WECOM(ChannelAccessConstants.WECOM_API_BASE_URL, ChannelAccessConstants.WECOM_PATH_ACCESS_TOKEN) {
        @Override
        MultiValueMap<String, String> tokenQuery(String appKey, String secret) {
            MultiValueMap<String, String> query = new LinkedMultiValueMap<>();
            query.add("corpid", WeComRobotKey.parse(appKey).corpId());
            query.add("corpsecret", secret);
            return query;
        }
    };

    private final String apiBaseUrl;
    private final String tokenPath;

    WeChatPlatform(String apiBaseUrl, String tokenPath) {
        this.apiBaseUrl = apiBaseUrl;
        this.tokenPath = tokenPath;
    }

    String apiBaseUrl() {
        return apiBaseUrl;
    }

    String tokenPath() {
        return tokenPath;
    }

    abstract MultiValueMap<String, String> tokenQuery(String appKey, String secret);
}
