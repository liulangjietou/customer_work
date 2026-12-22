package com.richard.fyoung.customeradmin.aiconfig.channelrobot;

import com.richard.fyoung.customerwork.core.constant.ChannelTypes;
import lombok.Getter;

import java.util.Arrays;

/**
 * 渠道类型枚举：{@link #DINGTALK}（Stream 模式）、{@link #WECHAT}（公众号回调 + 客服消息）、
 * {@link #WECOM}（企业微信自建应用回调 + 应用消息）。
 * @author owlzhangfq@gmail.com
 */
@Getter
public enum ChannelType {

    DINGTALK(ChannelTypes.DINGTALK),
    WECOM(ChannelTypes.WECOM),
    WECHAT(ChannelTypes.WECHAT);

    private final String code;

    ChannelType(String code) {
        this.code = code;
    }

    /** 按 code 查枚举，非法 code 返回 null（由调用方 fast fail）。 */
    public static ChannelType fromCode(String code) {
        return Arrays.stream(values())
            .filter(t -> t.code.equals(code))
            .findFirst()
            .orElse(null);
    }
}
