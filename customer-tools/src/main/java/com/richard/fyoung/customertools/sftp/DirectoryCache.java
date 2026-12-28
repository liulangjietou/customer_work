package com.richard.fyoung.customertools.sftp;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** 限制跨请求元数据缓存的存活时间及总量。仅缓存成功的列表，不缓存权限和文件内容。 */
final class DirectoryCache {
    private static final long TTL = Duration.ofSeconds(30).toNanos();
    private static final int MAX_CHARS = 8_000_000;
    private static final int MAX_DIRECTORIES = 128;

    record Key(String scope, String host, int port, String fingerprint, String user, String root, String path) {}
    private record Snapshot(long created, List<SftpEntry> entries, int weight) {}

    private final Map<Key, Snapshot> snapshots = new LinkedHashMap<>();
    private long generation;
    private int weight;

    List<SftpEntry> list(Key key, boolean refresh, Supplier<List<SftpEntry>> load) {
        if (key.scope() == null || key.scope().isBlank()) {
            return load.get();
        }
        long before;
        synchronized (this) {
            Snapshot existing = snapshots.get(key);
            if (!refresh && existing != null && System.nanoTime() - existing.created() < TTL) {
                return existing.entries();
            }
            before = generation;
        }
        // 不能在全局锁内访问网络。读取期间若发生写入，则不将旧快照写回。
        List<SftpEntry> entries = load.get();
        int cost = entries.stream().mapToInt(item -> 64 + item.path().length() + item.name().length()).sum();
        synchronized (this) {
            if (before == generation) {
                evict(key);
                if (cost <= MAX_CHARS) {
                    while (weight + cost > MAX_CHARS || snapshots.size() >= MAX_DIRECTORIES) {
                        evict(snapshots.keySet().iterator().next());
                    }
                    snapshots.put(key, new Snapshot(System.nanoTime(), entries, cost));
                    weight += cost;
                }
            }
        }
        return entries;
    }

    synchronized void invalidate(String fingerprint) {
        generation++;
        snapshots.keySet().stream().filter(key -> key.fingerprint().equals(fingerprint)).toList().forEach(this::evict);
    }

    private void evict(Key key) {
        Snapshot previous = snapshots.remove(key);
        if (previous != null) {
            weight -= previous.weight();
        }
    }
}
