package com.richard.fyoung.customerchannel.access.wechat;

import com.richard.fyoung.customerchannel.access.ChannelAccessConstants;
import com.richard.fyoung.customerchannel.access.support.WebClients;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.reactive.function.client.WebClient;

import java.io.IOException;
import java.time.Duration;
import java.util.function.Function;

/**
 * 公众号 / 企业微信业务接口客户端：带令牌调用，令牌失效时强刷一次再试。
 *
 * <p>「失效强刷一次」只写在这里，发消息与下载图片共用，不各自维护一份错误码判断。</p>
 * @author owlzhangfq@gmail.com
 */
public class WeChatApiClient {

    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration DOWNLOAD_TIMEOUT = Duration.ofSeconds(30);
    private static final ObjectMapper JSON = new ObjectMapper();

    private final WebClient webClient;
    private final WeChatAccessTokenClient tokenClient;

    public WeChatApiClient(WeChatPlatform platform) {
        this(webClient(platform.apiBaseUrl()), new WeChatAccessTokenClient(platform));
    }

    /** 仅供测试注入自定义 baseUrl 的 WebClient。 */
    public WeChatApiClient(WebClient webClient, WeChatAccessTokenClient tokenClient) {
        this.webClient = webClient;
        this.tokenClient = tokenClient;
    }

    /** 图片会整体读进内存，上限与后台附件大小一致，超出即失败。 */
    private static WebClient webClient(String baseUrl) {
        return WebClients.builder().baseUrl(baseUrl)
            .codecs(codecs -> codecs.defaultCodecs().maxInMemorySize(ChannelAccessConstants.IMAGE_MAX_BYTES))
            .build();
    }

    /** 提前换取令牌，凭证有误时在启动阶段就能看到。 */
    public void prewarm(String appKey, String secret) {
        tokenClient.getToken(appKey, secret);
    }

    /** 以 JSON 调用业务接口，返回平台 errcode（0 为成功）。 */
    public int post(String appKey, String secret, String path, Object body) {
        return withToken(appKey, secret, token -> {
            JsonNode root = webClient.post()
                .uri(uri -> uri.path(path).queryParam("access_token", token).build())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(body)
                .retrieve()
                .bodyToMono(JsonNode.class)
                .block(REQUEST_TIMEOUT);
            return new Reply(errcode(root), null);
        }).errcode();
    }

    /** 下载用户发来的临时素材；平台以 JSON 返回错误时抛出异常。 */
    public byte[] downloadMedia(String appKey, String secret, String mediaId) {
        Reply reply = withToken(appKey, secret, token -> {
            ResponseEntity<byte[]> response = webClient.get()
                .uri(uri -> uri.path(ChannelAccessConstants.WECHAT_PATH_MEDIA_GET)
                    .queryParam("access_token", token)
                    .queryParam("media_id", mediaId).build())
                .retrieve()
                .toEntity(byte[].class)
                .block(DOWNLOAD_TIMEOUT);
            byte[] data = response == null ? null : response.getBody();
            return new Reply(isJson(data) ? errcode(readJson(data)) : 0, data);
        });
        if (reply.errcode() != 0 || reply.data() == null) {
            throw new IllegalStateException("wechat media download failed, errcode=" + reply.errcode());
        }
        return reply.data();
    }

    private Reply withToken(String appKey, String secret, Function<String, Reply> call) {
        Reply reply = call.apply(tokenClient.getToken(appKey, secret));
        return ChannelAccessConstants.WECHAT_TOKEN_INVALID_ERRCODES.contains(reply.errcode())
            ? call.apply(tokenClient.forceRefresh(appKey, secret)) : reply;
    }

    private static int errcode(JsonNode root) {
        return root == null ? 0 : root.path("errcode").asInt(0);
    }

    /** 出错时两个平台的 Content-Type 并不统一，按内容判断比看响应头可靠；图片不会以左花括号开头。 */
    private static boolean isJson(byte[] data) {
        return data != null && data.length > 0 && data[0] == '{';
    }

    private static JsonNode readJson(byte[] data) {
        try {
            return JSON.readTree(data);
        } catch (IOException e) {
            throw new IllegalStateException("wechat media error response is not readable", e);
        }
    }

    private record Reply(int errcode, byte[] data) {
    }
}
