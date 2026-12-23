package com.richard.fyoung.customerwork.core.memory;

import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 进程内 Harness 分层记忆存储（{@code customer-work.harness.memory-store-mode=memory} 时装配）。
 *
 * <p>离线可测，但重启即清空、多副本各存各的——这正是引入本 SPI 要解决的问题，
 * 生产请用默认的 {@link MybatisHarnessMemoryStore}。</p>
 * @author owlzhangfq@gmail.com
 */
public class InMemoryHarnessMemoryStore implements HarnessMemoryStore {

    private final Map<String, HarnessMemorySnapshot> memories = new ConcurrentHashMap<>();

    @Override
    public HarnessMemorySnapshot load(String scopeId) {
        return memories.getOrDefault(scopeId, HarnessMemorySnapshot.NONE);
    }

    @Override
    public synchronized OptionalLong save(String scopeId, long expectedVersion, String content, String conflicts) {
        HarnessMemorySnapshot current = load(scopeId);
        if (current.version() != expectedVersion) {
            return OptionalLong.empty();
        }
        long version = expectedVersion + 1;
        memories.put(scopeId, new HarnessMemorySnapshot(version, current.erasedVersion(), content, conflicts));
        return OptionalLong.of(version);
    }

    @Override
    public synchronized void erase(String scopeId) {
        long version = load(scopeId).version() + 1;
        memories.put(scopeId, new HarnessMemorySnapshot(version, version, HarnessMemorySnapshot.EMPTY_CONTENT, null));
    }
}
