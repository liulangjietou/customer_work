package com.richard.fyoung.customerchannel.access.dingtalk;

import com.fasterxml.jackson.databind.JsonNode;
import com.richard.fyoung.customerchannel.access.model.ChannelImage;
import com.richard.fyoung.customerchannel.access.model.ChannelRobot;
import io.agentscope.extensions.channel.dingtalk.DingTalkAccessTokenProvider;
import org.springframework.http.MediaType;
import org.springframework.util.StringUtils;
import org.springframework.web.reactive.function.client.WebClient;

import java.net.URI;
import java.time.Duration;
import java.util.Map;

/**
 * 钉钉机器人图片下载：先用消息里的 downloadCode 换临时地址，再取图片。
 * @author owlzhangfq@gmail.com
 */
class DingTalkImageClient {

    private static final String PATH_DOWNLOAD = "/v1.0/robot/messageFiles/download";
    private static final String HEADER_ACCESS_TOKEN = "x-acs-dingtalk-access-token";
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration DOWNLOAD_TIMEOUT = Duration.ofSeconds(30);

    private final ChannelRobot robot;
    private final String apiBase;
    private final WebClient webClient;
    private final DingTalkAccessTokenProvider tokenProvider;

    DingTalkImageClient(ChannelRobot robot, String apiBase, WebClient webClient) {
        this.robot = robot;
        this.apiBase = apiBase;
        this.webClient = webClient;
        this.tokenProvider = new DingTalkAccessTokenProvider(apiBase, robot.getAppKey(), robot.getAppSecret());
    }

    ChannelImage download(String downloadCode) {
        JsonNode reply = webClient.post()
            .uri(URI.create(apiBase + PATH_DOWNLOAD))
            .header(HEADER_ACCESS_TOKEN, tokenProvider.token().block(REQUEST_TIMEOUT))
            .contentType(MediaType.APPLICATION_JSON)
            .bodyValue(Map.of("downloadCode", downloadCode, "robotCode", robot.getRobotCode()))
            .retrieve()
            .bodyToMono(JsonNode.class)
            .block(REQUEST_TIMEOUT);
        String url = reply == null ? "" : reply.path("downloadUrl").asText("");
        if (!StringUtils.hasText(url)) {
            throw new IllegalStateException("dingtalk image download url is missing");
        }
        // 临时地址自带签名参数，按原样请求，不能再做一次编码
        return ChannelImage.of(webClient.get().uri(URI.create(url)).retrieve()
            .bodyToMono(byte[].class).block(DOWNLOAD_TIMEOUT));
    }
}
