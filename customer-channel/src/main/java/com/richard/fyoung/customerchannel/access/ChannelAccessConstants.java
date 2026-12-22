package com.richard.fyoung.customerchannel.access;

import com.richard.fyoung.customerwork.core.constant.ChannelTypes;
import com.richard.fyoung.customerwork.core.constant.OpenApiProtocol;

import java.util.Set;

/**
 * 渠道接入层常量（避免魔法值）。
 *
 * <p>集中定义：开放 API 路径、指令关键字、回复话术、错误码。</p>
 *
 * <p>鉴权头与 SSE 事件名<b>不在这里</b>：那是与后台服务端共用的协议，定义在 starter 的
 * {@link OpenApiProtocol}，两侧引用同一处，避免改了服务端忘了客户端。</p>
 * @author owlzhangfq@gmail.com
 */
public final class ChannelAccessConstants {

    private ChannelAccessConstants() {
    }

    /** 渠道类型：钉钉（编码与后台 {@code ChannelType} 共用 {@link ChannelTypes} 一处定义）。 */
    public static final String CHANNEL_TYPE_DINGTALK = ChannelTypes.DINGTALK;
    /** 渠道类型：微信公众号。 */
    public static final String CHANNEL_TYPE_WECHAT = ChannelTypes.WECHAT;
    /** 渠道类型：企业微信自建应用。 */
    public static final String CHANNEL_TYPE_WECOM = ChannelTypes.WECOM;

    // ===== 开放 API 路径 =====
    public static final String PATH_ROBOTS = "/api/open/channel/robots";
    public static final String PATH_SESSION_RESOLVE = "/api/open/channel/sessions/resolve";
    public static final String PATH_SESSION_RESET = "/api/open/channel/sessions/reset";
    public static final String PATH_AGENT_CHAT = "/api/open/agents/{agentCode}/chat";
    public static final String PATH_AGENT_IMAGE_CHAT = "/api/open/agents/{agentCode}/chat/image";

    // ===== 会话模式（与 admin 侧 ai_channel_robot.session_mode 取值一致）=====
    /** 持续会话：同一外部用户复用同一 sessionId，多轮携带上下文。 */
    public static final String SESSION_MODE_CONTINUOUS = "continuous";
    /** 单次问答：每条消息独立会话，不携带历史上下文。 */
    public static final String SESSION_MODE_PER_MESSAGE = "per_message";
    /** 单次问答模式的一次性 sessionId 前缀（本地生成，不经 admin 会话映射）。 */
    public static final String ONESHOT_SESSION_PREFIX = OpenApiProtocol.CHANNEL_ONESHOT_SESSION_PREFIX;

    // ===== 指令关键字（文本 trim 后精确匹配则开启新会话）=====
    public static final String CMD_NEW_SLASH = "/new";
    public static final String CMD_NEW_CN = "新会话";

    // ===== 回复话术 =====
    public static final String HINT_NEW_SESSION = "已开启新会话，可以开始提问了";
    public static final String HINT_PER_MESSAGE_NO_RESET = "当前为单次问答模式，每条消息都是全新上下文，无需重置";
    public static final String HINT_NON_TEXT = "目前只支持文字和图片消息";
    public static final String HINT_IMAGE_FAIL = "图片没有收到，请重新发送，或者用文字描述一下";
    public static final String HINT_ERROR = "抱歉，服务暂时不可用，请稍后再试";

    /** 单张图片大小上限，与后台附件默认上限一致。 */
    public static final int IMAGE_MAX_BYTES = 10 * 1024 * 1024;

    // ===== 微信公众号（入站回调 + 客服消息主动推送）=====
    /** 微信 API 基地址。 */
    public static final String WECHAT_API_BASE_URL = "https://api.weixin.qq.com";
    /** 换取 access_token 路径（GET，grant_type=client_credential）。 */
    public static final String WECHAT_PATH_ACCESS_TOKEN = "/cgi-bin/token";
    /** 客服消息发送路径（POST，access_token 拼到 query）。 */
    public static final String WECHAT_PATH_CUSTOM_SEND = "/cgi-bin/message/custom/send";
    /** 回调必须在 5 秒内应答的固定成功串（返回它微信才认为投递成功、不再重试）。 */
    public static final String WECHAT_CALLBACK_SUCCESS = "success";
    /** 客服消息单条文本长度上限（保守取 1000 字符，超长分段多条发送）。 */
    public static final int WECHAT_SEGMENT_MAX_CHARS = 1000;
    /** access_token 提前刷新的时间窗（秒）：过期前 5 分钟即视为需要刷新。 */
    public static final int WECHAT_TOKEN_REFRESH_AHEAD_SECONDS = 300;
    /** 令牌无效或过期的业务错误码（强刷一次重试）：公众号用 40001，企业微信用 40014，过期都是 42001。 */
    public static final Set<Integer> WECHAT_TOKEN_INVALID_ERRCODES = Set.of(40001, 40014, 42001);
    /** 临时素材下载路径（公众号与企业微信相同）。 */
    public static final String WECHAT_PATH_MEDIA_GET = "/cgi-bin/media/get";
    /** 微信文本消息类型。 */
    public static final String WECHAT_MSG_TYPE_TEXT = "text";
    /** 微信图片消息类型。 */
    public static final String WECHAT_MSG_TYPE_IMAGE = "image";
    /** 微信事件通知类型。 */
    public static final String WECHAT_MSG_TYPE_EVENT = "event";
    /** 微信回调明文模式。 */
    public static final String WECHAT_CALLBACK_MODE_PLAINTEXT = "plaintext";
    /** 微信回调 AES 安全模式。 */
    public static final String WECHAT_CALLBACK_MODE_SAFE = "safe";

    // ===== 企业微信自建应用 =====
    /** 企业微信 API 基地址。 */
    public static final String WECOM_API_BASE_URL = "https://qyapi.weixin.qq.com";
    /** 换取 access_token 路径。 */
    public static final String WECOM_PATH_ACCESS_TOKEN = "/cgi-bin/gettoken";
    /** 应用消息发送路径。 */
    public static final String WECOM_PATH_MESSAGE_SEND = "/cgi-bin/message/send";
    /** 单条文本上限 2048 字节，汉字按 3 字节计留出余量。 */
    public static final int WECOM_SEGMENT_MAX_CHARS = 600;

    // ===== 错误码（error 日志占位符）=====
    public static final String CODE_ROBOTS_FETCH_FAIL = "CHANNEL-ACCESS-ROBOTS-FETCH-FAIL";
    public static final String CODE_REFRESH_FAIL = "CHANNEL-ACCESS-REFRESH-FAIL";
    public static final String CODE_START_FAIL = "CHANNEL-ACCESS-START-FAIL";
    public static final String CODE_STOP_FAIL = "CHANNEL-ACCESS-STOP-FAIL";
    public static final String CODE_CHAT_FAIL = "CHANNEL-ACCESS-CHAT-FAIL";
    public static final String CODE_REPLY_FAIL = "CHANNEL-ACCESS-REPLY-FAIL";
    public static final String CODE_HANDLE_FAIL = "CHANNEL-ACCESS-HANDLE-FAIL";
    public static final String CODE_IMAGE_LOAD_FAIL = "CHANNEL-ACCESS-IMAGE-LOAD-FAIL";
    public static final String CODE_WECOM_SEND_FAIL = "CHANNEL-ACCESS-WECOM-SEND-FAIL";
    public static final String CODE_WECHAT_TOKEN_FAIL = "CHANNEL-ACCESS-WECHAT-TOKEN-FAIL";
    public static final String CODE_WECHAT_SEND_FAIL = "CHANNEL-ACCESS-WECHAT-SEND-FAIL";
    public static final String CODE_WECHAT_CALLBACK_FAIL = "CHANNEL-ACCESS-WECHAT-CALLBACK-FAIL";
    public static final String CODE_WECHAT_UNKNOWN_APPID = "CHANNEL-ACCESS-WECHAT-UNKNOWN-APPID";
    public static final String CODE_WECHAT_REPLAY_STORE_FAIL = "CHANNEL-ACCESS-WECHAT-REPLAY-STORE-FAIL";
}
