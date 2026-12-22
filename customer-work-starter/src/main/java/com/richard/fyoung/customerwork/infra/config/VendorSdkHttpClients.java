package com.richard.fyoung.customerwork.infra.config;

import com.anthropic.backends.AnthropicBackend;
import com.anthropic.client.AnthropicClient;
import com.google.genai.ApiClient;
import com.google.genai.Client;
import io.agentscope.extensions.model.anthropic.AnthropicChatModel;
import io.agentscope.extensions.model.gemini.GeminiChatModel;
import okhttp3.OkHttpClient;
import org.springframework.util.StringUtils;

import java.lang.reflect.Field;
import java.time.Duration;

/**
 * 给没有开放 HTTP 客户端注入口的厂商 SDK 换上受控客户端。
 *
 * <p>框架的 Anthropic / Gemini 模型只暴露代理设置，内部客户端是私有字段。两家的反射全部集中在这里：
 * 字段改名或类型变化时直接抛错、拒绝建模，绝不退回无约束客户端。{@code ModelHttpEgressContractTest}
 * 用真实 HTTP 往返钉住替换确实生效，升级框架或 SDK 时先看它。</p>
 *
 * @author owlzhangfq@gmail.com
 */
final class VendorSdkHttpClients {

    /** 与 Anthropic SDK 自带客户端一致的 HTTP/2 保活间隔。 */
    private static final Duration ANTHROPIC_PING_INTERVAL = Duration.ofMinutes(1);

    private VendorSdkHttpClients() {
    }

    /** 用公开构造器组装受控的 Anthropic 客户端，再替换模型持有的那一个。 */
    static AnthropicChatModel restrict(AnthropicChatModel model, String apiKey, String baseUrl,
                                       ModelHttpEgress egress) {
        AnthropicBackend.Builder backend = AnthropicBackend.builder().apiKey(apiKey);
        if (StringUtils.hasText(baseUrl)) {
            backend.baseUrl(baseUrl);
        }
        // 单次请求的超时由 SDK 按 RequestOptions 覆盖，这里只需保留它关闭连接级重试与保活的设置
        OkHttpClient client = egress.restrict(new OkHttpClient.Builder()
            .retryOnConnectionFailure(false)
            .pingInterval(ANTHROPIC_PING_INTERVAL)).build();
        AnthropicClient original = read(AnthropicChatModel.class, "client", model, AnthropicClient.class);
        AnthropicClient restricted = original.withOptions(options -> options.httpClient(
            new com.anthropic.client.okhttp.OkHttpClient(client, backend.build())));
        write(AnthropicChatModel.class, "client", model, restricted);
        return model;
    }

    /** Gemini 的各子服务共享同一个 ApiClient，只替换它内部的 OkHttpClient。 */
    static GeminiChatModel restrict(GeminiChatModel model, ModelHttpEgress egress) {
        Client client = read(GeminiChatModel.class, "client", model, Client.class);
        ApiClient apiClient = read(Client.class, "apiClient", client, ApiClient.class);
        OkHttpClient original = read(ApiClient.class, "httpClient", apiClient, OkHttpClient.class);
        write(ApiClient.class, "httpClient", apiClient, egress.restrict(original.newBuilder()).build());
        return model;
    }

    private static <T> T read(Class<?> owner, String fieldName, Object target, Class<T> type) {
        try {
            return type.cast(accessible(owner, fieldName).get(target));
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw incompatible(owner, fieldName, e);
        }
    }

    private static void write(Class<?> owner, String fieldName, Object target, Object value) {
        try {
            accessible(owner, fieldName).set(target, value);
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw incompatible(owner, fieldName, e);
        }
    }

    private static Field accessible(Class<?> owner, String fieldName) throws NoSuchFieldException {
        Field field = owner.getDeclaredField(fieldName);
        field.setAccessible(true);
        return field;
    }

    private static IllegalStateException incompatible(Class<?> owner, String fieldName, Exception cause) {
        return new IllegalStateException("model sdk http client cannot be restricted, refuse to build: "
            + owner.getSimpleName() + "." + fieldName, cause);
    }
}
