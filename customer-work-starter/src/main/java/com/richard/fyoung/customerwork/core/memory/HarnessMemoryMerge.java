package com.richard.fyoung.customerwork.core.memory;

import com.richard.fyoung.customerwork.core.constant.AgentFileNames;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * 分层记忆的三方合并：以上次同步的内容为基准，把本机改动并入权威存储的最新内容。
 *
 * @param files     合并后的整组文件
 * @param conflicts 两边都改了同一个文件、又无法自动合并时，本机那份未被采用的内容
 * @author owlzhangfq@gmail.com
 */
record HarnessMemoryMerge(Map<String, String> files, List<Conflict> conflicts) {

    /** 一条未被采用的内容，随记忆一起保存，清除时一并删除。 */
    record Conflict(String path, String content, long detectedAtMs) {
    }

    /**
     * 逐个文件合并。
     *
     * <p>只有一边改过的取改过的那边；两边都只是往按日要点后面追加的，两段都保留；其余情况以已经写入
     * 权威存储的为准，本机那份记为冲突。一边删除、另一边修改时保留修改过的内容。</p>
     */
    static HarnessMemoryMerge merge(Map<String, String> base, Map<String, String> local, Map<String, String> stored) {
        Map<String, String> merged = new TreeMap<>();
        List<Conflict> conflicts = new ArrayList<>();
        Set<String> paths = new TreeSet<>(base.keySet());
        paths.addAll(local.keySet());
        paths.addAll(stored.keySet());
        for (String path : paths) {
            String original = base.get(path);
            String mine = local.get(path);
            String theirs = stored.get(path);
            String result;
            if (Objects.equals(mine, original) || Objects.equals(mine, theirs)) {
                result = theirs;
            } else if (Objects.equals(theirs, original) || theirs == null) {
                result = mine;
            } else if (mine == null) {
                result = theirs;
            } else if (bothAppended(path, original, mine, theirs)) {
                String appended = mine.substring(original == null ? 0 : original.length());
                result = theirs.endsWith("\n") || appended.startsWith("\n") ? theirs + appended : theirs + "\n" + appended;
            } else {
                result = theirs;
                conflicts.add(new Conflict(path, mine, System.currentTimeMillis()));
            }
            if (result != null) {
                merged.put(path, result);
            }
        }
        return new HarnessMemoryMerge(merged, conflicts);
    }

    /** 按日要点只会往后追加；整理后的 MEMORY.md 是整篇重写，拼接只会产生两份互相矛盾的画像。 */
    private static boolean bothAppended(String path, String original, String mine, String theirs) {
        String prefix = original == null ? "" : original;
        return !path.endsWith(AgentFileNames.MEMORY_MD) && mine.startsWith(prefix) && theirs.startsWith(prefix);
    }
}
