package com.richard.fyoung.customerwork.core.memory;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 长期记忆召回质量：一把能分辨好坏的尺子。
 *
 * <h3>为什么需要它</h3>
 * <p>召回打分改了到底是变好还是变坏，光看代码说不清。报告 P1-16 指出召回靠字符重合度，
 * 但"有多差"从来没被量过——而这决定了该小改算法还是该上向量检索（后者要加列、要迁移、
 * 每条事实与每次查询都要调 embedding）。</p>
 *
 * <h3>用例分两组，这一点是关键</h3>
 * <p>混在一起算总召回率<b>会得出错误结论</b>：改成 bigram 打分后总召回率从 0.80 掉到 0.60，
 * 看起来是退步；但掉的那几条全是「忌口 vs 过敏」这类<b>没有共同实词</b>的同义改写——
 * 旧算法在它们上"召回成功"靠的是虚词碰巧命中，而同一个策略会把
 * 「我的那个是不是耳机的」的正确答案挤出前三（见 {@link #functionWordsMustNotDominate}）。</p>
 *
 * <p>用例现已外置到 {@code eval/memory-recall-eval-cases.json} 并扩充至 24 条多样化用户事实，
 * 拆分为「字面相关」「同义改写」「虚词干扰」「空召回负例」四组，同步输出 Recall@K、Top1 与 MRR。</p>
 *
 * @author owlzhangfq@gmail.com
 */
class MemoryRecallQualityTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static MemoryEvalDataset dataset;

    @BeforeAll
    static void loadDataset() throws Exception {
        try (InputStream in = new ClassPathResource("eval/memory-recall-eval-cases.json").getInputStream()) {
            dataset = MAPPER.readValue(in, MemoryEvalDataset.class);
        }
    }

    @Test
    @DisplayName("打印两组召回质量（Recall@K / Top1 / MRR）")
    void printRecall() {
        System.out.println("[记忆召回·字面] " + evaluate(dataset.literalCases()));
        System.out.println("[记忆召回·同义改写] " + evaluate(dataset.semanticCases()));
    }

    /**
     * 字面相关的查询必须全部召回。
     *
     * <p>长期记忆召不回来，等于智能体每次都在和一个陌生人说话——
     * 用户会明确感到「我上次说过的它不记得」。</p>
     */
    @Test
    @DisplayName("字面相关的查询全部召回")
    void literalQueriesFullyRecalled() {
        Report report = evaluate(dataset.literalCases());

        assertTrue(report.recall >= 1.0,
            "共享实词的查询没能全部召回，打分策略有问题：" + report);
        assertTrue(report.mrr >= 0.85,
            "字面相关查询排序 MRR 偏低：" + report);
    }

    /**
     * 同义改写当前召不回——这条<b>记录现状</b>，不是在描述待修缺陷。
     *
     * <p>真正的解法是向量召回：给 {@code cw_long_term_memory} 加向量列、
     * 每条事实入库时调一次 embedding。那要连迁移与 embedding 成本一起评估，是独立的一件事。</p>
     *
     * <p><b>如果哪天这条断言红了</b>，说明有人接上了语义召回——那时该把这一组并入
     * 字面组的要求，而不是把断言改回去。</p>
     */
    @Test
    @DisplayName("同义改写当前召不回（现状记录，待向量召回补齐）")
    void semanticParaphraseNotYetRecalled() {
        Report report = evaluate(dataset.semanticCases());

        assertTrue(report.recall < 1.0,
            "同义改写全召回了——若确实接上了语义召回，请把这一组并入字面组的要求，"
                + "而不是留着这条已经恒真的断言：" + report);
    }

    /**
     * 虚词不该主导排序。
     *
     * <p>这是字符重合度打分最典型的失效：「的」「是」「我」几乎出现在每条事实里，
     * 查询里虚词越多，越多无关事实拿到分数。改动前实测：
     * 「我的那个是不是耳机的」召回的前三是手机尾号、收货地址、支付方式——唯独没有耳机那条。</p>
     */
    @Test
    @DisplayName("虚词不应主导排序")
    void functionWordsMustNotDominate() {
        for (FunctionWordCase c : dataset.functionWordDominationCases()) {
            List<String> hits = FactRelevanceScorer.topMatches(dataset.facts(), c.query(), dataset.topK());

            assertTrue(!hits.isEmpty() && hits.get(0).contains(c.expectedTop1Contains()),
                c.id() + " 排在第一的不是期望事实（含「" + c.expectedTop1Contains() + "」），说明虚词主导了排序：" + hits);
        }
    }

    /** 整句都是虚词或与记忆完全无关时返回空，而不是硬凑几条无关记忆塞进提示词。 */
    @Test
    @DisplayName("整句虚词或无关查询不召回任何东西")
    void allStopWordQueryRecallsNothing() {
        for (String query : dataset.emptyRecallQueries()) {
            List<String> hits = FactRelevanceScorer.topMatches(dataset.facts(), query, dataset.topK());
            assertTrue(hits.isEmpty(),
                "查询「" + query + "」把无关记忆塞进提示词比不召回更糟：" + hits);
        }
    }

    private Report evaluate(List<RecallCase> cases) {
        int recalled = 0;
        int top1 = 0;
        double reciprocalRankSum = 0.0;
        List<String> misses = new ArrayList<>();
        for (RecallCase c : cases) {
            String expectedFact = dataset.facts().get(c.expectedFactIndex());
            List<String> hits = FactRelevanceScorer.topMatches(dataset.facts(), c.query(), dataset.topK());
            int rank = hits.indexOf(expectedFact);
            if (rank >= 0) {
                recalled++;
                if (rank == 0) {
                    top1++;
                }
                reciprocalRankSum += 1.0 / (rank + 1);
            } else {
                misses.add(c.id() + ":" + c.query());
            }
        }
        int total = cases.size();
        return new Report((double) recalled / total, (double) top1 / total,
            reciprocalRankSum / total, total, misses);
    }

    private record Report(double recall, double top1, double mrr, int total, List<String> misses) {

        @Override
        public String toString() {
            return String.format("Recall@%d=%.2f Top1=%.2f MRR=%.2f (共 %d 条)%s",
                dataset.topK(), recall, top1, mrr, total, misses.isEmpty() ? "" : " 未召回：" + misses);
        }
    }

    private record MemoryEvalDataset(
        int topK,
        List<String> facts,
        List<RecallCase> literalCases,
        List<RecallCase> semanticCases,
        List<FunctionWordCase> functionWordDominationCases,
        List<String> emptyRecallQueries
    ) {
    }

    private record RecallCase(String id, String query, int expectedFactIndex) {
    }

    private record FunctionWordCase(String id, String query, String expectedTop1Contains) {
    }
}
