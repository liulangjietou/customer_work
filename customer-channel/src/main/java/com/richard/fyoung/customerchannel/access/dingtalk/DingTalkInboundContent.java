package com.richard.fyoung.customerchannel.access.dingtalk;

import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.List;

/**
 * 钉钉机器人消息里用户说的内容：文本、图片，或图文混排（群里 @机器人 并贴图时就是这一种）。
 *
 * @param text          文本，没有时为空串
 * @param downloadCodes 图片下载凭证，按出现顺序
 * @author owlzhangfq@gmail.com
 */
record DingTalkInboundContent(String text, List<String> downloadCodes) {

    private static final String MSG_TYPE_TEXT = "text";
    private static final String MSG_TYPE_PICTURE = "picture";
    private static final String MSG_TYPE_RICH_TEXT = "richText";
    private static final String FIELD_DOWNLOAD_CODE = "downloadCode";

    static DingTalkInboundContent of(JsonNode data) {
        String msgType = data.path("msgtype").asText("");
        JsonNode content = data.path("content");
        if (MSG_TYPE_TEXT.equalsIgnoreCase(msgType)) {
            return new DingTalkInboundContent(data.path("text").path("content").asText(""), List.of());
        }
        List<String> codes = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        if (MSG_TYPE_PICTURE.equalsIgnoreCase(msgType)) {
            collect(content, text, codes);
        } else if (MSG_TYPE_RICH_TEXT.equalsIgnoreCase(msgType)) {
            content.path("richText").forEach(part -> collect(part, text, codes));
        }
        return new DingTalkInboundContent(text.toString().trim(), List.copyOf(codes));
    }

    boolean hasText() {
        return StringUtils.hasText(text);
    }

    private static void collect(JsonNode part, StringBuilder text, List<String> codes) {
        text.append(part.path("text").asText(""));
        String code = part.path(FIELD_DOWNLOAD_CODE).asText("");
        if (StringUtils.hasText(code)) {
            codes.add(code);
        }
    }
}
