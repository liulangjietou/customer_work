package com.richard.fyoung.customerwork.core.support;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把用户的问法拆成可用于字面匹配的检索词。
 *
 * <p>中文按相邻两字切分，近似一个词；英文、数字整段保留。标点只起分隔作用，
 * 两个字都是虚词的组合（「的那」「怎么」）不带信息，直接丢弃。</p>
 *
 * <p>长期记忆与常见问题检索共用这一份，避免各自维护停用词。</p>
 * @author owlzhangfq@gmail.com
 */
public final class QueryTerms {

    /**
     * 中文高频虚词。
     *
     * <p>刻意只收最高频的那些：停用词表越长，越容易把真正的关键词误杀
     * （「号」在「手机尾号」里是关键信息）。</p>
     */
    private static final Set<String> STOP_WORDS = Set.of(
        "的", "了", "是", "在", "我", "你", "他", "她", "它", "们",
        "有", "和", "就", "不", "人", "都", "一", "上", "也", "很",
        "到", "说", "要", "去", "会", "着", "没", "看", "好", "自",
        "这", "那", "个", "吗", "呢", "吧", "啊", "把", "被", "给",
        "什", "么", "怎", "样", "还", "能", "可", "以", "过", "呀");

    private static final Pattern SEGMENT =
        Pattern.compile("(?<han>\\p{IsHan}+)|[\\p{L}\\p{M}\\p{N}&&[^\\p{IsHan}]]+");

    private QueryTerms() {
    }

    /** 提取检索词，按出现顺序去重；没有任何有效信息时返回空集合。 */
    public static Set<String> extract(String query) {
        Set<String> terms = new LinkedHashSet<>();
        if (query == null) {
            return terms;
        }
        Matcher matcher = SEGMENT.matcher(query.replaceAll("\\s+(?=\\p{IsHan})", ""));
        while (matcher.find()) {
            String han = matcher.group("han");
            if (han == null) {
                terms.add(matcher.group());
            } else {
                addHanTerms(han, terms);
            }
        }
        return terms;
    }

    /**
     * 只取不含虚词的检索词，用于按覆盖比例判断是否相关。
     *
     * <p>「还可以退货吗」会切出「以退」这类跨词的衔接片段，它们不会出现在条目里，计入总数只会把比例拉低。
     * 一个都不剩时（如「好评」）退回全部检索词。</p>
     */
    public static Set<String> extractKeyTerms(String query) {
        Set<String> all = extract(query);
        Set<String> key = new LinkedHashSet<>(all);
        key.removeIf(term -> term.codePoints().anyMatch(c -> STOP_WORDS.contains(Character.toString(c))));
        return key.isEmpty() ? all : key;
    }

    private static void addHanTerms(String segment, Set<String> terms) {
        if (segment.length() == 1) {
            if (!STOP_WORDS.contains(segment)) {
                terms.add(segment);
            }
            return;
        }
        for (int i = 0; i + 1 < segment.length(); i++) {
            String term = segment.substring(i, i + 2);
            // 只要有一个是实词就保留：宁可多留，不可误杀关键词
            if (!STOP_WORDS.contains(term.substring(0, 1)) || !STOP_WORDS.contains(term.substring(1))) {
                terms.add(term);
            }
        }
    }
}
