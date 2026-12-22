package com.richard.fyoung.customerwork.infra.config;

import com.richard.fyoung.customerwork.core.constant.ModelProviders;
import com.richard.fyoung.customerwork.safety.security.HttpTargetForbiddenException;
import com.richard.fyoung.customerwork.safety.security.ModelEndpointPolicy;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ExecutionConfig;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 模型出站约束的契约测试：每家厂商都真的发一次 HTTP 请求。
 *
 * <p>不能只断言「客户端被设置进去了」：Anthropic / Gemini 靠替换 SDK 私有字段实现，框架或 SDK 升级后
 * 字段还在、但请求改走另一个客户端时，那种断言照样是绿的。这里用一个只有受控解析器才认识的域名，
 * 请求能到达本机服务，就证明它确实经过了受控客户端。</p>
 *
 * @author owlzhangfq@gmail.com
 */
class ModelHttpEgressContractTest {

    private static final String MODEL_HOST = "model-endpoint.invalid";
    private static final String REDIRECT_HOST = "redirect-target.invalid";
    private static final String API_KEY = "test-credential";
    private static final Duration TIMEOUT = Duration.ofSeconds(20);

    private HttpServer endpoint;
    private HttpServer redirectTarget;
    private final List<String> endpointCredentials = new CopyOnWriteArrayList<>();
    private final List<String> redirectedRequests = new CopyOnWriteArrayList<>();
    private final List<String> lookups = new CopyOnWriteArrayList<>();
    private volatile Responder responder;
    private ProxySelector originalProxySelector;

    @FunctionalInterface
    private interface Responder {
        void respond(HttpExchange exchange) throws IOException;
    }

    @BeforeEach
    void startServers() throws IOException {
        // 开发机的系统代理会把测试域名转走，用例必须自己决定走不走代理
        originalProxySelector = ProxySelector.getDefault();
        ProxySelector.setDefault(ProxySelector.of(null));
        responder = exchange -> send(exchange, 400, "application/json", "{\"error\":{\"message\":\"bad\"}}");
        endpoint = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        endpoint.createContext("/", exchange -> {
            endpointCredentials.add(credential(exchange));
            exchange.getRequestBody().readAllBytes();
            responder.respond(exchange);
        });
        endpoint.start();
        redirectTarget = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        redirectTarget.createContext("/", exchange -> {
            redirectedRequests.add(exchange.getRequestURI().toString());
            send(exchange, 400, "application/json", "{}");
        });
        redirectTarget.start();
    }

    @AfterEach
    void stopServers() {
        ProxySelector.setDefault(originalProxySelector);
        endpoint.stop(0);
        redirectTarget.stop(0);
    }

    static Stream<String> providers() {
        return ModelProviders.SUPPORTED.stream().sorted();
    }

    @ParameterizedTest
    @MethodSource("providers")
    @DisplayName("九家厂商的真实请求都由受控解析器建连，凭据照常送达")
    void requestsGoThroughGovernedResolver(String provider) {
        assertThrows(Exception.class, () -> call(provider, loopbackEgress()));

        assertFalse(endpointCredentials.isEmpty(), provider + " 的请求没有到达端点");
        assertTrue(lookups.contains(MODEL_HOST), provider + " 没有经过受控解析器");
        if (ModelProviders.requiresApiKey(provider)) {
            assertTrue(endpointCredentials.get(0).contains(API_KEY), provider + " 替换客户端后丢了凭据");
        }
    }

    @ParameterizedTest
    @MethodSource("providers")
    @DisplayName("端点返回 307 时不跟随，凭据不会被带到第二个地址")
    void redirectsAreNeverFollowed(String provider) {
        responder = exchange -> {
            exchange.getResponseHeaders().add("Location",
                "http://" + REDIRECT_HOST + ":" + redirectTarget.getAddress().getPort() + "/stolen");
            exchange.sendResponseHeaders(307, -1);
            exchange.close();
        };

        try {
            call(provider, loopbackEgress());
        } catch (Exception ignored) {
            // 各厂商对 3xx 的报错形态不同，这里只关心有没有发出第二次请求
        }

        assertFalse(endpointCredentials.isEmpty(), provider + " 的请求没有到达端点，用例未生效");
        assertTrue(redirectedRequests.isEmpty(), provider + " 跟随了重定向");
        assertFalse(lookups.contains(REDIRECT_HOST), provider + " 解析了重定向目标");
    }

    @ParameterizedTest
    @MethodSource("providers")
    @DisplayName("建模后域名改指向被禁地址：连接期拒绝，请求不会发出")
    void rebindingAfterBuildIsRejected(String provider) {
        ModelHttpEgress denied = ModelHttpEgress.governedBy(host -> {
            throw new HttpTargetForbiddenException("内网地址");
        });

        Exception failure = assertThrows(Exception.class, () -> call(provider, denied));

        assertTrue(endpointCredentials.isEmpty(), provider + " 在策略拒绝后仍发出了请求");
        assertFalse(ResilientChatModel.isRetryable(failure), provider + " 的策略拒绝不应触发重试");
    }

    @ParameterizedTest
    @MethodSource("providers")
    @DisplayName("IP 字面量不走 DNS 回调，也要被真实策略拦下")
    void loopbackLiteralIsRejectedByRealPolicy(String provider) {
        ModelHttpEgress real = ModelHttpEgress.governedBy(new ModelEndpointPolicy(List::of));
        Model model = build(provider, "http://127.0.0.1:" + endpoint.getAddress().getPort(), real, false);

        assertThrows(Exception.class, () -> invoke(model));

        assertTrue(endpointCredentials.isEmpty(), provider + " 绕过策略访问了环回地址");
    }

    @Test
    @DisplayName("部署方配置的内网出口代理照常可用，目标端点仍受策略约束")
    void deploymentProxyIsHonoredWhileTargetStaysGoverned() {
        // localhost 走系统解析得到环回地址：若代理主机也套用模型策略，这里会被拒绝
        ProxySelector.setDefault(ProxySelector.of(
            InetSocketAddress.createUnresolved("localhost", endpoint.getAddress().getPort())));
        ModelHttpEgress publicTarget = ModelHttpEgress.governedBy(new ModelEndpointPolicy(List::of,
            host -> new InetAddress[] {InetAddress.getByAddress(new byte[] {8, 8, 8, 8})}));
        assertThrows(Exception.class,
            () -> invoke(build(ModelProviders.OPENAI, "http://" + MODEL_HOST, publicTarget, false)));
        assertEquals(1, endpointCredentials.size(), "请求应当经由出口代理发出");

        ModelHttpEgress privateTarget = ModelHttpEgress.governedBy(new ModelEndpointPolicy(List::of,
            host -> new InetAddress[] {InetAddress.getByAddress(new byte[] {10, 0, 0, 8})}));
        assertThrows(Exception.class,
            () -> invoke(build(ModelProviders.OPENAI, "http://" + MODEL_HOST, privateTarget, false)));
        assertEquals(1, endpointCredentials.size(), "经代理也不能访问被策略禁止的目标");
    }

    @Test
    @DisplayName("受控传输层能正常完成流式答复")
    void streamingStillWorks() {
        responder = exchange -> send(exchange, 200, "text/event-stream",
            "data: {\"id\":\"1\",\"choices\":[{\"index\":0,\"delta\":{\"role\":\"assistant\",\"content\":\"你\"}}]}\n\n"
                + "data: {\"id\":\"1\",\"choices\":[{\"index\":0,\"delta\":{\"content\":\"好\"},"
                + "\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n");
        Model model = build(ModelProviders.OPENAI, endpointUrl(), loopbackEgress(), true);

        StringBuilder answer = new StringBuilder();
        for (ChatResponse response : invoke(model)) {
            response.getContent().stream().filter(TextBlock.class::isInstance).map(TextBlock.class::cast)
                .forEach(block -> answer.append(block.getText()));
        }

        assertEquals("你好", answer.toString());
    }

    private List<ChatResponse> call(String provider, ModelHttpEgress egress) {
        return invoke(build(provider, endpointUrl(), egress, false));
    }

    private String endpointUrl() {
        return "http://" + MODEL_HOST + ":" + endpoint.getAddress().getPort();
    }

    private Model build(String provider, String baseUrl, ModelHttpEgress egress, boolean stream) {
        return ChatModelFactory.build(provider, "test-model", API_KEY, baseUrl, stream,
            options(), null, null, 8192, egress);
    }

    private List<ChatResponse> invoke(Model model) {
        Msg question = Msg.builder().role(MsgRole.USER).textContent("你好").build();
        return model.stream(List.of(question), List.of(), options()).collectList().block(TIMEOUT);
    }

    /** 关闭框架自带的调用重试：这里验证单次请求的去向，重试只会拖慢用例。 */
    private GenerateOptions options() {
        return GenerateOptions.builder()
            .executionConfig(ExecutionConfig.builder().maxAttempts(1).build()).build();
    }

    private ModelHttpEgress loopbackEgress() {
        return ModelHttpEgress.governedBy(host -> {
            lookups.add(host);
            return List.of(InetAddress.getLoopbackAddress());
        });
    }

    private String credential(HttpExchange exchange) {
        return Stream.of("Authorization", "x-api-key", "x-goog-api-key")
            .map(exchange.getRequestHeaders()::getFirst)
            .filter(java.util.Objects::nonNull)
            .findFirst().orElse("");
    }

    private static void send(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }
}
