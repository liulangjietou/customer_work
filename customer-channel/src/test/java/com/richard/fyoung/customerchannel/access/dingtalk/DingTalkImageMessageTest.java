package com.richard.fyoung.customerchannel.access.dingtalk;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customerchannel.access.model.ChannelRobot;
import com.richard.fyoung.customerchannel.access.support.WebClients;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 钉钉图片与图文消息：内容解析与两步下载。 */
class DingTalkImageMessageTest {

    @Test
    void content_shouldReadTextPictureAndRichText() throws Exception {
        assertEquals(new DingTalkInboundContent("你好", List.of()),
            parse("{\"msgtype\":\"text\",\"text\":{\"content\":\"你好\"}}"));
        assertEquals(new DingTalkInboundContent("", List.of("c1")),
            parse("{\"msgtype\":\"picture\",\"content\":{\"downloadCode\":\"c1\"}}"));

        DingTalkInboundContent rich = parse("{\"msgtype\":\"richText\",\"content\":{\"richText\":["
            + "{\"text\":\"这个坏了\"},{\"type\":\"picture\",\"downloadCode\":\"c1\"},"
            + "{\"type\":\"picture\",\"downloadCode\":\"c2\"}]}}");
        assertEquals(new DingTalkInboundContent("这个坏了", List.of("c1", "c2")), rich);
        assertTrue(DingTalkStreamConnector.textOf(rich).contains("2 张图片"), "没识别的图片要让智能体知道");

        DingTalkInboundContent file = parse("{\"msgtype\":\"file\",\"content\":{\"downloadCode\":\"f1\"}}");
        assertFalse(file.hasText());
        assertTrue(file.downloadCodes().isEmpty(), "文件不能当图片下载");
    }

    @Test
    void download_shouldExchangeCodeThenFetchSignedUrlUnchanged() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String base = "http://127.0.0.1:" + server.getAddress().getPort();
        AtomicReference<String> exchangeBody = new AtomicReference<>();
        AtomicReference<String> exchangeToken = new AtomicReference<>();
        AtomicReference<String> signedQuery = new AtomicReference<>();
        server.createContext("/v1.0/oauth2/accessToken",
            exchange -> respond(exchange, "{\"accessToken\":\"tok\",\"expireIn\":7200}".getBytes(StandardCharsets.UTF_8)));
        server.createContext("/v1.0/robot/messageFiles/download", exchange -> {
            exchangeToken.set(exchange.getRequestHeaders().getFirst("x-acs-dingtalk-access-token"));
            exchangeBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, ("{\"downloadUrl\":\"" + base + "/oss?Signature=a%2Bb%3D\"}")
                .getBytes(StandardCharsets.UTF_8));
        });
        server.createContext("/oss", exchange -> {
            signedQuery.set(exchange.getRequestURI().getRawQuery());
            respond(exchange, new byte[] {(byte) 0x89, 'P', 'N', 'G'});
        });
        server.start();
        try {
            ChannelRobot robot = new ChannelRobot(1L, "dingtalk", "客服", "ak", "sk", "robot-1", "agent", null, 1L);
            assertEquals("png", new DingTalkImageClient(robot, base, WebClients.builder().build())
                .download("c1").extension());
        } finally {
            server.stop(0);
        }
        assertEquals("tok", exchangeToken.get());
        assertTrue(exchangeBody.get().contains("\"c1\"") && exchangeBody.get().contains("\"robot-1\""));
        assertEquals("Signature=a%2Bb%3D", signedQuery.get(), "签名地址再编码一次就会失效");
    }

    private static DingTalkInboundContent parse(String json) throws IOException {
        return DingTalkInboundContent.of(new ObjectMapper().readTree(json));
    }

    private static void respond(HttpExchange exchange, byte[] body) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", body[0] == '{' ? "application/json" : "image/png");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }
}
