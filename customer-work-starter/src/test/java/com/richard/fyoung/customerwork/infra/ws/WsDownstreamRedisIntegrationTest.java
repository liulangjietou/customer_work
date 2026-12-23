package com.richard.fyoung.customerwork.infra.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.redisson.Redisson;
import org.redisson.api.RedissonClient;
import org.redisson.config.Config;
import reactor.core.publisher.Sinks;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.BooleanSupplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * 两个副本经真实 Redis 互通：定向消息、全体坐席通知、跨副本顶号与中断后的补拉通知。
 *
 * <p>每个副本经自己的转发端口连 Redis，断开转发即模拟该副本与 Redis 失联，不影响本机其他客户端。</p>
 */
class WsDownstreamRedisIntegrationTest {

    private static final String HOST = "127.0.0.1";
    private static final int REDIS_PORT = 6379;
    private static final String TENANT_A = "ws-tenant-a";
    private static final String TENANT_B = "ws-tenant-b";

    private Replica first;
    private Replica second;

    @BeforeEach
    void setUp() throws Exception {
        assumeTrue(redisUsable(), "Redis 不可达或需要密码，跳过跨副本广播集成测试");
        String topic = "cw:ws:test:" + UUID.randomUUID();
        first = new Replica(topic);
        second = new Replica(topic);
    }

    @AfterEach
    void tearDown() throws Exception {
        if (first != null) {
            first.close();
        }
        if (second != null) {
            second.close();
        }
    }

    @Test
    void messages_shouldReachConnectionsOnTheOtherReplica_inBothDirections() {
        List<String> user = first.connectUser(TENANT_A, "u1");
        List<String> agent = second.connectAgent(TENANT_A, "a1");

        TenantContext.runWith(TENANT_A, () -> {
            assertTrue(second.registry.pushToUser("u1", frame("坐席回复")));
            assertTrue(first.registry.pushToAgent("a1", frame("用户消息")));
        });

        await(() -> user.size() == 1 && agent.size() == 1);
        assertTrue(user.get(0).contains("坐席回复"));
        assertTrue(agent.get(0).contains("用户消息"));
    }

    @Test
    void queueNotice_shouldReachEveryAgentOfTheTenant_onBothReplicas() {
        List<String> localAgent = first.connectAgent(TENANT_A, "a1");
        List<String> remoteAgent = second.connectAgent(TENANT_A, "a2");
        List<String> otherTenantAgent = second.connectAgent(TENANT_B, "a3");

        TenantContext.runWith(TENANT_A, () -> first.registry.broadcastToAgents(WsFrame.ticketNew(Map.of("id", "t1"))));

        await(() -> remoteAgent.size() == 1);
        assertEquals(1, localAgent.size());
        assertEquals(List.of(), otherTenantAgent, "待办通知不能越出本租户");
    }

    /** 旧连接留在原副本时，定向消息会被它吞掉并当作已送达。 */
    @Test
    void reconnectingToAnotherReplica_shouldRetireTheOldConnection() {
        List<String> stale = first.connectUser(TENANT_A, "u1");
        // 先后按毫秒时间戳判断，同一毫秒内建连时留下哪一条是随机的，这里要确保第二条确实更晚
        long connectedAt = System.currentTimeMillis();
        await(() -> System.currentTimeMillis() > connectedAt);
        List<String> current = second.connectUser(TENANT_A, "u1");
        await(() -> first.registry.onlineUsers() == 0);

        TenantContext.runWith(TENANT_A, () -> assertTrue(first.registry.pushToUser("u1", frame("新消息"))));

        await(() -> current.size() == 1);
        assertEquals(List.of(), stale);
    }

    @Test
    void lostSubscription_shouldAskLocalConnectionsToResync_afterRecovery() throws Exception {
        List<String> user = second.connectUser(TENANT_A, "u1");

        second.link.cut();
        await(() -> !second.broadcaster.subscribed() || !second.link.connected());
        TenantContext.runWith(TENANT_A, () -> first.registry.pushToUser("u1", frame("中断期间的回复")));
        second.link.restore();

        await(() -> user.stream().anyMatch(json -> json.contains(WsFrame.TYPE_RESYNC)));
        assertTrue(user.stream().noneMatch(json -> json.contains("中断期间的回复")), "发布订阅不补发，只能靠补拉");

        TenantContext.runWith(TENANT_A, () -> first.registry.pushToUser("u1", frame("恢复后的回复")));
        await(() -> user.stream().anyMatch(json -> json.contains("恢复后的回复")));
        assertEquals(1, user.stream().filter(json -> json.contains("恢复后的回复")).count(), "重新订阅后不得重复投递");
    }

    @Test
    void failedPublish_shouldAskOtherReplicasToResync_afterRecovery() throws Exception {
        List<String> user = second.connectUser(TENANT_A, "u1");

        first.link.cut();
        TenantContext.runWith(TENANT_A, () -> assertFalse(first.registry.pushToUser("u1", frame("没发出去的回复"))));
        first.link.restore();

        await(() -> user.stream().anyMatch(json -> json.contains(WsFrame.TYPE_RESYNC)));
        TenantContext.runWith(TENANT_A, () -> assertTrue(first.registry.pushToUser("u1", frame("恢复后的回复"))));
        await(() -> user.stream().anyMatch(json -> json.contains("恢复后的回复")));
    }

    private static WsFrame frame(String content) {
        return WsFrame.chat(Map.of(WsFrame.KEY_CONTENT, content));
    }

    private static void await(BooleanSupplier condition) {
        long deadline = System.nanoTime() + Duration.ofSeconds(20).toNanos();
        while (!condition.getAsBoolean()) {
            assertTrue(System.nanoTime() < deadline, "等待跨副本投递超时");
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
    }

    private static boolean redisUsable() {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(HOST, REDIS_PORT), 500);
            socket.setSoTimeout(500);
            socket.getOutputStream().write("PING\r\n".getBytes());
            return socket.getInputStream().read() == '+';
        } catch (IOException e) {
            return false;
        }
    }

    /** 一个客服端副本：独立的 Redis 客户端、广播器与连接登记处。 */
    private static final class Replica implements AutoCloseable {
        private final RedisLink link = new RedisLink();
        private final RedissonClient redisson;
        private final RedissonWsDownstreamBroadcaster broadcaster;
        private final WsSessionRegistry registry;

        private Replica(String topic) throws IOException {
            Config config = new Config();
            config.useSingleServer().setAddress("redis://" + HOST + ":" + link.port())
                .setTimeout(300).setConnectTimeout(300).setRetryAttempts(1)
                .setConnectionMinimumIdleSize(1).setConnectionPoolSize(4).setPingConnectionInterval(200);
            redisson = Redisson.create(config);
            broadcaster = new RedissonWsDownstreamBroadcaster(redisson, topic, null, Duration.ofMillis(200));
            registry = new WsSessionRegistry(new ObjectMapper(), broadcaster);
            await(broadcaster::subscribed);
        }

        private List<String> connectUser(String tenant, String userId) {
            return collect(TenantContext.callWith(tenant, () -> registry.registerUser(userId)));
        }

        private List<String> connectAgent(String tenant, String agentId) {
            return collect(TenantContext.callWith(tenant, () -> registry.registerAgent(agentId)));
        }

        private static List<String> collect(Sinks.Many<String> sink) {
            List<String> frames = new CopyOnWriteArrayList<>();
            sink.asFlux().subscribe(frames::add);
            return frames;
        }

        @Override
        public void close() throws Exception {
            redisson.shutdown();
            link.close();
        }
    }

    /** 副本到 Redis 的一段可随时断开、恢复的转发。 */
    private static final class RedisLink implements AutoCloseable {
        private final ServerSocket server = new ServerSocket(0, 50, InetAddress.getByName(HOST));
        private final List<Socket> sockets = new CopyOnWriteArrayList<>();
        private volatile boolean open = true;

        private RedisLink() throws IOException {
            daemon(this::acceptLoop);
        }

        private int port() {
            return server.getLocalPort();
        }

        private boolean connected() {
            return open;
        }

        private void cut() {
            open = false;
            sockets.forEach(RedisLink::closeQuietly);
            sockets.clear();
        }

        private void restore() {
            open = true;
        }

        private void acceptLoop() {
            while (!server.isClosed()) {
                try {
                    Socket client = server.accept();
                    if (!open) {
                        closeQuietly(client);
                        continue;
                    }
                    Socket upstream = new Socket(HOST, REDIS_PORT);
                    sockets.add(client);
                    sockets.add(upstream);
                    daemon(() -> pump(client, upstream));
                    daemon(() -> pump(upstream, client));
                } catch (IOException e) {
                    if (server.isClosed()) {
                        return;
                    }
                }
            }
        }

        private static void pump(Socket from, Socket to) {
            byte[] buffer = new byte[8192];
            try {
                InputStream in = from.getInputStream();
                OutputStream out = to.getOutputStream();
                int read;
                while ((read = in.read(buffer)) >= 0) {
                    out.write(buffer, 0, read);
                    out.flush();
                }
            } catch (IOException e) {
                // 断开转发时两侧都会走到这里
            } finally {
                closeQuietly(from);
                closeQuietly(to);
            }
        }

        private static void daemon(Runnable task) {
            Thread thread = new Thread(task, "redis-link");
            thread.setDaemon(true);
            thread.start();
        }

        private static void closeQuietly(Socket socket) {
            try {
                socket.close();
            } catch (IOException e) {
                // 已关闭
            }
        }

        @Override
        public void close() throws IOException {
            cut();
            server.close();
        }
    }
}
