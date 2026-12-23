package com.richard.fyoung.customerwork.core.memory;

/**
 * 某主体分层记忆在权威存储里的当前状态。
 *
 * @param version       存储版本，每次写入或清除都会变大；0 表示没有记录
 * @param erasedVersion 最近一次清除时的版本，0 表示从未清除；基于更早版本的工作副本不得再写回
 * @param content       整组记忆文件，无记录时为 null
 * @param conflicts     同文件冲突中未被采用的内容，没有时为 null
 * @author owlzhangfq@gmail.com
 */
public record HarnessMemorySnapshot(long version, long erasedVersion, String content, String conflicts) {

    /** 清除后的内容：保留空记录而不删行，其它副本才能看出自己手里的版本已经作废。 */
    static final String EMPTY_CONTENT = "{}";

    /** 没有记录。 */
    public static final HarnessMemorySnapshot NONE = new HarnessMemorySnapshot(0, 0, null, null);

    /** 权威存储里是否有记录。 */
    public boolean exists() {
        return version != 0;
    }
}
