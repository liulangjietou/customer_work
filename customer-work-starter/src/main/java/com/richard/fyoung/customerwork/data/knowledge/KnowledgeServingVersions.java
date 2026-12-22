package com.richard.fyoung.customerwork.data.knowledge;

import com.richard.fyoung.customerwork.data.knowledge.entity.KnowledgeVersionDO;

import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 同一个知识库发布过多个版本时，客服检索到底用哪一个。
 *
 * <p>旧版本会保留 {@code READY}，因为历史消息里的引用还要能打开原文；但检索只能用最后发布的那一版，
 * 否则新旧两版说法不同的政策会一起送给模型。以发布时间而不是版本号为准，这样重新发布旧版本就是回滚。</p>
 *
 * <p>客服端检索与后台“客服在用”的标识都调用这里，两边不能各算一遍。</p>
 *
 * @author owlzhangfq@gmail.com
 */
public final class KnowledgeServingVersions {

    /** 同一毫秒内发布两版时，用版本主键保证结果稳定。 */
    private static final Comparator<KnowledgeVersionDO> LAST_PUBLISHED =
        Comparator.comparing(KnowledgeVersionDO::getSyncedAtMs, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(KnowledgeVersionDO::getKbVersionId, Comparator.nullsFirst(Comparator.naturalOrder()));

    private KnowledgeServingVersions() {
    }

    /** 每个知识库只保留最后发布的可读版本；入参须属于同一租户。 */
    public static List<KnowledgeVersionDO> select(Collection<KnowledgeVersionDO> versions) {
        if (versions == null || versions.isEmpty()) {
            return List.of();
        }
        Map<String, KnowledgeVersionDO> byKnowledgeBase = new LinkedHashMap<>();
        for (KnowledgeVersionDO version : versions) {
            if (version.getAccessStatus() == KnowledgeProjectionStatus.READY) {
                byKnowledgeBase.merge(version.getKbCode(), version,
                    (left, right) -> LAST_PUBLISHED.compare(left, right) >= 0 ? left : right);
            }
        }
        return List.copyOf(byKnowledgeBase.values());
    }
}
