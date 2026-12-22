package com.richard.fyoung.customerchannel.access.wecom;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customerchannel.access.support.WebClients;
import com.richard.fyoung.customerchannel.access.wechat.WeChatAccessTokenClient;
import com.richard.fyoung.customerchannel.access.wechat.WeChatApiClient;
import com.richard.fyoung.customerchannel.access.wechat.WeChatPlatform;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.reactive.function.client.WebClient;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 企业微信接口调用：换令牌、发应用消息、下载图片，对着本机模拟服务发真实 HTTP 请求。 */
class WeComApiTest {

    private static final String APP_KEY = "ww01:1000002";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 1, 2};

    private final List<String> tokenQueries = new CopyOnWriteArrayList<>();
    private final List<JsonNode> sent = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private WeChatApiClient client;

    @BeforeEach
    void setUp() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/cgi-bin/gettoken", exchange -> {
            tokenQueries.add(exchange.getRequestURI().getQuery());
            respond(exchange, ("{\"errcode\":0,\"access_token\":\"tok-" + tokenQueries.size()
                + "\",\"expires_in\":7200}").getBytes(StandardCharsets.UTF_8));
        });
        // 第一个令牌视为已失效，企业微信对此返回 40014
        server.createContext("/cgi-bin/message/send", exchange -> {
            if (exchange.getRequestURI().getQuery().contains("tok-1")) {
                respond(exchange, "{\"errcode\":40014}".getBytes(StandardCharsets.UTF_8));
                return;
            }
            sent.add(new ObjectMapper().readTree(exchange.getRequestBody()));
            respond(exchange, "{\"errcode\":0}".getBytes(StandardCharsets.UTF_8));
        });
        server.createContext("/cgi-bin/media/get", exchange -> respond(exchange,
            exchange.getRequestURI().getQuery().contains("media_id=ok") ? PNG
                : "{\"errcode\":40007,\"errmsg\":\"invalid media_id\"}".getBytes(StandardCharsets.UTF_8)));
        server.start();
        WebClient webClient = WebClients.builder()
            .baseUrl("http://127.0.0.1:" + server.getAddress().getPort()).build();
        client = new WeChatApiClient(webClient, new WeChatAccessTokenClient(WeChatPlatform.WECOM, webClient));
    }

    @AfterEach
    void tearDown() {
        server.stop(0);
    }

    @Test
    void send_shouldRefreshInvalidTokenAndAddressTheApp() {
        new WeComAppMessageSender(client).send(APP_KEY, "s3cret", "zhangsan", "你好");

        assertEquals(List.of("corpid=ww01&corpsecret=s3cret", "corpid=ww01&corpsecret=s3cret"), tokenQueries);
        assertEquals(1, sent.size());
        assertEquals("zhangsan", sent.get(0).path("touser").asText());
        assertEquals(1000002, sent.get(0).path("agentid").asInt());
        assertEquals("你好", sent.get(0).path("text").path("content").asText());
    }

    @Test
    void send_shouldKeepEverySegmentWithinByteLimit() {
        String answer = "退".repeat(1500);
        new WeComAppMessageSender(client).send(APP_KEY, "s3cret", "zhangsan", answer);

        StringBuilder received = new StringBuilder();
        for (JsonNode message : sent) {
            String content = message.path("text").path("content").asText();
            assertTrue(content.getBytes(StandardCharsets.UTF_8).length <= 2048, "企业微信单条上限 2048 字节");
            received.append(content);
        }
        assertEquals(answer, received.toString());
    }

    @Test
    void downloadMedia_shouldReturnBytesAndFailOnErrorBody() {
        assertArrayEquals(PNG, client.downloadMedia(APP_KEY, "s3cret", "ok"));
        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> client.downloadMedia(APP_KEY, "s3cret", "gone"));
        assertTrue(error.getMessage().contains("40007"));
    }

    @Test
    void robotKey_shouldRequireCorpAndNumericAgent() {
        assertEquals(new WeComRobotKey("ww01", 1000002), WeComRobotKey.parse(APP_KEY));
        for (String invalid : new String[] {null, "ww01", "ww01:", "ww01:abc", ":1", "ww01:1:2"}) {
            assertThrows(IllegalArgumentException.class, () -> WeComRobotKey.parse(invalid));
        }
    }

    private static void respond(HttpExchange exchange, byte[] body) throws IOException {
        exchange.getResponseHeaders().add("Content-Type", body[0] == '{' ? "application/json" : "image/png");
        exchange.sendResponseHeaders(200, body.length);
        exchange.getResponseBody().write(body);
        exchange.close();
    }
}
