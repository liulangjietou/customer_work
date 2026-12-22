package com.richard.fyoung.customeradmin.openapi.dto;

import jakarta.validation.constraints.NotBlank;

/**
 * 开放 API 图片对话的表单字段，图片本身随 {@code file} 上传。
 * 与 {@link OpenChatRequest} 的差别只在 {@code message} 可空：用户常常只发一张图，不配文字。
 * @author owlzhangfq@gmail.com
 */
public record OpenImageChatRequest(
    @NotBlank(message = "sessionId 不能为空") String sessionId,
    String message,
    @NotBlank(message = "channelType 不能为空") String channelType,
    @NotBlank(message = "appKey 不能为空") String appKey,
    @NotBlank(message = "externalUserId 不能为空") String externalUserId) {

    /** 归属校验与会话定位沿用文本对话的同一份事实。 */
    public OpenChatRequest toChatRequest() {
        return new OpenChatRequest(sessionId, message == null ? "" : message.strip(),
            channelType, appKey, externalUserId);
    }
}
