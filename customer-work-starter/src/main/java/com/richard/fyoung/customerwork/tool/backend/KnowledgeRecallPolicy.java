package com.richard.fyoung.customerwork.tool.backend;

import com.richard.fyoung.customerwork.tool.backend.entity.KnowledgeCandidateDO;
import com.richard.fyoung.customerwork.tool.backend.entity.KnowledgeDO;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 常见问题的召回规则：哪些候选算命中，按什么顺序给模型。
 *
 * <p>判定刻意从严。查不到会记为知识缺口，由运营补充；拿不相干的条目凑数则既误导回答，又掩盖缺口。</p>
 * @author owlzhangfq@gmail.com
 */
public final class KnowledgeRecallPolicy {

    private static final int RECALL_LIMIT = 5;
    private static final int MIN_KEYWORD_LENGTH = 2;
    private static final Pattern KEYWORD_SEPARATOR = Pattern.compile("[,，、;；\\s]+");

    private KnowledgeRecallPolicy() {
    }

    /**
     * 从候选里选出真正命中的条目。
     *
     * <p>问题里直接出现运营维护的关键词，或者条目覆盖了至少一半检索词，才算命中。
     * 前者排在前面，其次看覆盖多少。</p>
     *
     * @param termCount 问题拆出的检索词个数
     */
    public static List<KnowledgeDO> select(String query, int termCount, List<KnowledgeCandidateDO> candidates) {
        String normalized = query.toLowerCase(Locale.ROOT);
        return candidates.stream()
            .map(candidate -> new Scored(candidate, keywordHits(normalized, candidate.getKeyword())))
            .filter(scored -> scored.keywordHits > 0 || scored.candidate.getMatchedTerms() * 2 >= termCount)
            .sorted(Comparator.comparingLong(Scored::keywordHits).reversed()
                .thenComparing(scored -> scored.candidate.getMatchedTerms(), Comparator.reverseOrder())
                .thenComparing(scored -> scored.candidate.getId()))
            .limit(RECALL_LIMIT)
            .<KnowledgeDO>map(Scored::candidate)
            .toList();
    }

    private static long keywordHits(String normalizedQuery, String keywords) {
        if (keywords == null) {
            return 0;
        }
        return Arrays.stream(KEYWORD_SEPARATOR.split(keywords.toLowerCase(Locale.ROOT)))
            .filter(keyword -> keyword.length() >= MIN_KEYWORD_LENGTH)
            .filter(normalizedQuery::contains)
            .distinct()
            .count();
    }

    private record Scored(KnowledgeCandidateDO candidate, long keywordHits) {
    }
}
