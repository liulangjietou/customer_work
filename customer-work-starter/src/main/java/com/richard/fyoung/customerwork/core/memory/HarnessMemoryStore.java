package com.richard.fyoung.customerwork.core.memory;

import java.util.OptionalLong;

/**
 * Harness 分层记忆的权威存储 SPI（{@code HarnessAgent} 的 {@code MEMORY.md} 与按日要点）。
 *
 * <p><b>为什么需要它</b>：框架的分层记忆只读写 workspace 里的文件，
 * 而 workspace 在容器里、随实例销毁而丢，多副本之间还各写各的。本 SPI 把权威副本挪进 MySQL，
 * workspace 里那份退化成可随时重建的工作副本——同步两边由
 * {@link HarnessMemorySyncService} 负责。手法与 admin-server 的 {@code AgentMemoryStore} 一致，
 * 但两者键空间不同（那边按 agentCode，这边按记忆主体 {@link MemorySubjectKey#scopeId()}），故各自建表而不强行合并。</p>
 *
 * <p>两种实现，由 {@link HarnessMemoryStoreConfig} 按 {@code customer-work.harness.memory-store-mode} 选型：
 * {@code jdbc}（默认，{@code cw_harness_memory} 表）| {@code memory}（进程内，离线可测）。</p>
 * @author owlzhangfq@gmail.com
 */
public interface HarnessMemoryStore {

    /** 读取某主体的当前状态；从未保存过返回 {@link HarnessMemorySnapshot#NONE}。 */
    HarnessMemorySnapshot load(String scopeId);

    /**
     * 仅当存储仍是调用方读到的版本时才写入，避免覆盖其它副本刚写的内容。
     *
     * @param expectedVersion 调用方读到的版本；0 表示当时没有记录
     * @return 写入后的版本；版本已变化时返回空，调用方应重新读取后合并
     */
    OptionalLong save(String scopeId, long expectedVersion, String content, String conflicts);

    /** 清除某主体的记忆与冲突记录，并提升版本，使其它副本基于旧版本的写入全部失效。 */
    void erase(String scopeId);
}
