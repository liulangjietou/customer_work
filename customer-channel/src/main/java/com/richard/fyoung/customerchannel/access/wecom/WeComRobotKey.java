package com.richard.fyoung.customerchannel.access.wecom;

import com.richard.fyoung.customerwork.core.constant.ChannelTypes;

/**
 * 企业微信自建应用标识。同一企业可以有多个应用，后台的 AppKey 因此保存为 {@code CorpID:AgentId}。
 * @author owlzhangfq@gmail.com
 */
public record WeComRobotKey(String corpId, int agentId) {

    public static WeComRobotKey parse(String appKey) {
        if (appKey == null || !appKey.matches(ChannelTypes.WECOM_APP_KEY_PATTERN)) {
            throw new IllegalArgumentException("wecom app key must be CorpID:AgentId");
        }
        int separator = appKey.indexOf(ChannelTypes.WECOM_APP_KEY_SEPARATOR);
        return new WeComRobotKey(appKey.substring(0, separator), Integer.parseInt(appKey.substring(separator + 1)));
    }

    /** 由回调地址中的两段路径还原后台保存的 AppKey。 */
    public static String appKeyOf(String corpId, String agentId) {
        return corpId + ChannelTypes.WECOM_APP_KEY_SEPARATOR + agentId;
    }
}
