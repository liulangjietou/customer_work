package com.richard.fyoung.customerwork.infra.config;

import com.richard.fyoung.customerwork.safety.security.HttpTargetForbiddenException;
import com.richard.fyoung.customerwork.safety.security.ModelEndpointPolicy;
import io.agentscope.core.model.transport.HttpTransport;
import io.agentscope.core.model.transport.HttpTransportConfig;
import io.agentscope.core.model.transport.OkHttpTransport;
import okhttp3.Dns;
import okhttp3.OkHttpClient;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ProxySelector;
import java.net.SocketAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * 模型推理请求的出站方式：谁提供了这个端点，决定它受不受出网策略约束。
 *
 * <p>保存期与构建期校验 baseUrl 只能证明「校验那一刻」的 DNS 结果合规；真正携带 API Key 的请求由厂商 SDK
 * 自己再解析一次域名、并默认跟随重定向，两处都可能把凭据带到未授权地址。受约束模式把策略放进连接层：
 * 连接使用的就是校验通过的那一组地址，且任何 3xx 都不跟随。</p>
 *
 * <ul>
 *   <li>{@link #deploymentTrusted()}：端点来自 yml / 环境变量，由部署方掌控。沿用框架默认客户端，
 *       本机 Ollama（{@code localhost:11434}）这类部署因此不受影响；</li>
 *   <li>{@link #governedBy(ModelEndpointPolicy)}：端点来自后台库或 Nacos 热配置，必须受策略约束。</li>
 * </ul>
 *
 * <p>它是建模入口的必传参数而不是可选项：漏传时编译不过，好过运行时静默退回无约束客户端。</p>
 *
 * @author owlzhangfq@gmail.com
 */
public final class ModelHttpEgress {

    private static final ModelHttpEgress DEPLOYMENT_TRUSTED = new ModelHttpEgress(null);

    /** 连接期解析器：返回已通过策略的地址，不合规时抛 {@link HttpTargetForbiddenException}。 */
    private final Function<String, List<InetAddress>> connectionResolver;

    private ModelHttpEgress(Function<String, List<InetAddress>> connectionResolver) {
        this.connectionResolver = connectionResolver;
    }

    /** 端点由部署方在 yml / 环境变量里给定，沿用厂商客户端的默认行为。 */
    public static ModelHttpEgress deploymentTrusted() {
        return DEPLOYMENT_TRUSTED;
    }

    /** 端点来自后台或热配置，每次建连都重新套用策略并禁止重定向。 */
    public static ModelHttpEgress governedBy(ModelEndpointPolicy policy) {
        return new ModelHttpEgress(policy::resolveForConnection);
    }

    /** 包内测试构造：把测试域名解析到本机服务，验证各厂商的真实请求确实经过这里。 */
    static ModelHttpEgress governedBy(Function<String, List<InetAddress>> connectionResolver) {
        return new ModelHttpEgress(connectionResolver);
    }

    boolean isGoverned() {
        return connectionResolver != null;
    }

    /**
     * 供框架 {@code httpTransport(...)} 使用的受控传输层，超时与框架默认值一致。
     *
     * <p>每个模型实例独占一个客户端：框架关闭传输层时会停掉整个连接池与调度器，共享会让一个模型的释放
     * 波及其它模型。</p>
     */
    HttpTransport newTransport() {
        HttpTransportConfig config = HttpTransportConfig.defaults();
        OkHttpClient client = restrict(new OkHttpClient.Builder()
            .connectTimeout(config.getConnectTimeout())
            .readTimeout(config.getReadTimeout())
            .writeTimeout(config.getWriteTimeout())).build();
        return OkHttpTransport.builder().client(client).config(config).build();
    }

    /** 在厂商 SDK 自己的客户端配置之上叠加出站约束，超时、拦截器等其余设置原样保留。 */
    OkHttpClient.Builder restrict(OkHttpClient.Builder builder) {
        if (!isGoverned()) {
            throw new IllegalStateException("deployment trusted egress must not restrict http client");
        }
        DeploymentProxySelector proxySelector = new DeploymentProxySelector(ProxySelector.getDefault());
        // OkHttp 对 IP 字面量、以及经代理转发的目标都不走 Dns 回调，需在发起请求前单独过一遍策略；
        // 放在最前面，避免 SDK 自带的重试拦截器对策略拒绝反复退避
        builder.interceptors().add(0, chain -> {
            lookup(chain.request().url().host());
            return chain.proceed(chain.request());
        });
        return builder
            .followRedirects(false)
            .followSslRedirects(false)
            .proxySelector(proxySelector)
            .dns(hostname -> proxySelector.isProxyHost(hostname)
                ? Dns.SYSTEM.lookup(hostname) : lookup(hostname));
    }

    /**
     * 策略拒绝转成 {@link UnknownHostException}：OkHttp 只把 {@code IOException} 当作正常失败路径，
     * 运行时异常会从异步调用的工作线程直接抛出。文案含 forbidden，重试层据此识别为不可重试。
     */
    private List<InetAddress> lookup(String hostname) throws UnknownHostException {
        try {
            return connectionResolver.apply(hostname);
        } catch (HttpTargetForbiddenException e) {
            UnknownHostException denied = new UnknownHostException(
                "model endpoint forbidden by egress policy: " + hostname);
            denied.initCause(e);
            throw denied;
        }
    }

    /**
     * 沿用部署方在 JVM 级别配置的出口代理，并记住代理自身的主机名。
     *
     * <p>代理通常在内网，它的地址由部署方给定、不是模型端点，不能拿模型出网策略去拦；目标端点仍由请求前的
     * 拦截器校验。走代理时最终的域名解析发生在代理侧，固定 DNS 的保证到代理为止。</p>
     */
    private static final class DeploymentProxySelector extends ProxySelector {

        private final ProxySelector delegate;
        private final Set<String> proxyHosts = ConcurrentHashMap.newKeySet();

        private DeploymentProxySelector(ProxySelector delegate) {
            this.delegate = delegate;
        }

        @Override
        public List<Proxy> select(URI uri) {
            List<Proxy> proxies = delegate == null ? List.of(Proxy.NO_PROXY) : delegate.select(uri);
            for (Proxy proxy : proxies) {
                if (proxy.address() instanceof InetSocketAddress address) {
                    proxyHosts.add(address.getHostString());
                }
            }
            return proxies;
        }

        @Override
        public void connectFailed(URI uri, SocketAddress address, IOException failure) {
            if (delegate != null) {
                delegate.connectFailed(uri, address, failure);
            }
        }

        private boolean isProxyHost(String hostname) {
            return proxyHosts.contains(hostname);
        }
    }
}
