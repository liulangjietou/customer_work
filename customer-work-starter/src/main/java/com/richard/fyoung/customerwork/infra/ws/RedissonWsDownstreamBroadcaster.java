package com.richard.fyoung.customerwork.infra.ws;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import org.redisson.api.RTopic;
import org.redisson.api.RedissonClient;
import org.redisson.api.listener.StatusListener;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.scheduler.Schedulers;

import java.io.Serializable;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 基于 Redis 发布订阅的跨副本下行推送。
 *
 * <p><b>回环防护</b>：每个副本启动时生成一个进程内唯一的 {@code nodeId}，广播帧带上它，
 * 订阅端遇到自己发的直接丢弃。没有这一层，A 发出的帧会被 A 自己收到并再次尝试本地投递——
 * 单副本时是空转，多副本时若投递失败又触发广播就会形成消息风暴。</p>
 *
 * <p><b>失败退回"本地投递失败"而不是抛异常</b>：下行推送是旁路，Redis 抖动不该让
 * 坐席端的回复接口报错。</p>
 *
 * <p><b>中断之后要补拉</b>：发布订阅不保存消息，中断期间的下行就此丢失，而浏览器到本副本的连接一直正常，
 * 不会触发客户端的重连补拉。因此两种中断恢复后都要通知客户端核对已保存的记录：
 * 本副本重新订阅成功，通知自己的连接；本副本发布失败后恢复，请其他副本通知它们的连接。</p>
 *
 * @author owlzhangfq@gmail.com
 */
public class RedissonWsDownstreamBroadcaster implements WsDownstreamBroadcaster {

    private static final Logger log = LoggerFactory.getLogger(RedissonWsDownstreamBroadcaster.class);

    static final String METRIC_SUBSCRIBED = "customerwork.ws.broadcast.subscribed";
    static final String METRIC_FAILURES = "customerwork.ws.broadcast.failures";
    private static final Duration DEFAULT_RECOVERY_INTERVAL = Duration.ofSeconds(5);

    /** 本副本标识：用于识别并丢弃自己发出的广播。 */
    private final String nodeId = UUID.randomUUID().toString();

    private final RTopic topic;
    private final Duration recoveryInterval;
    private final Counter failures;
    private final AtomicBoolean subscribed = new AtomicBoolean();
    /** 发布失败后置位：期间不再逐帧等待 Redis 超时，由恢复探测统一收尾。 */
    private final AtomicBoolean publishInterrupted = new AtomicBoolean();

    public RedissonWsDownstreamBroadcaster(RedissonClient redisson, String topicName) {
        this(redisson, topicName, null, DEFAULT_RECOVERY_INTERVAL);
    }

    public RedissonWsDownstreamBroadcaster(RedissonClient redisson, String topicName,
                                           MeterRegistry meterRegistry, Duration recoveryInterval) {
        this.topic = redisson.getTopic(topicName);
        this.recoveryInterval = recoveryInterval;
        this.failures = registerMetrics(meterRegistry);
        log.info("ws downstream broadcaster enabled, topic={} nodeId={}", topicName, nodeId);
    }

    @Override
    public boolean broadcast(WsDownstreamTarget target, String id, String frameJson) {
        if (publishInterrupted.get()) {
            return false;
        }
        WsDownstreamMessage message = new WsDownstreamMessage(nodeId, target.name(), id, frameJson);
        if (target == WsDownstreamTarget.USER_TAKEOVER || target == WsDownstreamTarget.AGENT_TAKEOVER) {
            // 顶号发生在握手线程上，不等待 Redis 往返；它与后续帧没有顺序要求
            topic.publishAsync(message).whenComplete((received, error) -> {
                if (error != null) {
                    publishFailed(target, id, error);
                }
            });
            return true;
        }
        try {
            topic.publish(message);
            return true;
        } catch (Exception e) {
            publishFailed(target, id, e);
            return false;
        }
    }

    @Override
    public void subscribe(WsDownstreamDelivery delivery) {
        // 状态监听必须先注册：频道已订阅后再加，收不到首次订阅事件，状态会一直显示未订阅
        AtomicBoolean firstSubscription = new AtomicBoolean(true);
        topic.addListener(new StatusListener() {
            @Override
            public void onSubscribe(String channel) {
                subscribed.set(true);
                if (!firstSubscription.compareAndSet(true, false)) {
                    log.info("ws downstream resubscribed, topic={} nodeId={}", channel, nodeId);
                    delivery.resync();
                }
            }

            @Override
            public void onUnsubscribe(String channel) {
                subscribed.set(false);
                log.error("ws downstream unsubscribed, code={} topic={} nodeId={}",
                    "WS-BROADCAST-UNSUBSCRIBED", channel, nodeId);
            }
        });
        topic.addListener(WsDownstreamMessage.class, (channel, message) -> receive(message, delivery));
    }

    @Override
    public boolean crossReplica() {
        return true;
    }

    @Override
    public boolean subscribed() {
        return subscribed.get();
    }

    private void receive(WsDownstreamMessage message, WsDownstreamDelivery delivery) {
        if (message == null || nodeId.equals(message.nodeId())) {
            // 自己发出的：本地早就试过了，再投一次没有意义，且可能形成回环
            return;
        }
        try {
            delivery.deliver(WsDownstreamTarget.valueOf(message.target()), message.id(), message.frameJson());
        } catch (Exception e) {
            log.error("ws downstream delivery failed, code={} target={} id={}",
                "WS-DELIVERY-FAIL", message.target(), message.id(), e);
        }
    }

    private void publishFailed(WsDownstreamTarget target, String id, Throwable error) {
        if (failures != null) {
            failures.increment();
        }
        log.error("ws downstream broadcast failed, code={} target={} id={}",
            "WS-BROADCAST-FAIL", target, id, error);
        if (publishInterrupted.compareAndSet(false, true)) {
            scheduleRecovery();
        }
    }

    private void scheduleRecovery() {
        Schedulers.boundedElastic().schedule(this::recover, recoveryInterval.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** 恢复探测本身就是补拉通知：发得出去说明通道已恢复，其他副本随即让客户端核对中断期间的记录。 */
    private void recover() {
        try {
            topic.publish(new WsDownstreamMessage(nodeId, WsDownstreamTarget.RESYNC.name(), "", ""));
            publishInterrupted.set(false);
            log.info("ws downstream broadcast recovered, nodeId={}", nodeId);
        } catch (Exception e) {
            log.error("ws downstream broadcast still unavailable, code={} nodeId={}",
                "WS-BROADCAST-RECOVERY-FAIL", nodeId, e);
            scheduleRecovery();
        }
    }

    private Counter registerMetrics(MeterRegistry meterRegistry) {
        if (meterRegistry == null) {
            return null;
        }
        Gauge.builder(METRIC_SUBSCRIBED, subscribed, state -> state.get() ? 1D : 0D).register(meterRegistry);
        return meterRegistry.counter(METRIC_FAILURES);
    }

    /** 广播帧。必须可序列化——Redisson 要把它编码后放进 Redis 频道。 */
    public record WsDownstreamMessage(String nodeId, String target, String id, String frameJson)
        implements Serializable {
    }
}
