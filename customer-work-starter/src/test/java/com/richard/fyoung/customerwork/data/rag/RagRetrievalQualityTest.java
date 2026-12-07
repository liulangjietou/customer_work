package com.richard.fyoung.customerwork.data.rag;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.rag.model.Document;
import io.agentscope.core.rag.model.DocumentMetadata;
import io.agentscope.core.rag.model.RetrieveConfig;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * RAG 知识库检索质量离线评测集：用 Recall@K / Top1 / MRR 量化 {@link InMemoryKeywordKnowledge} 的真实表现。
 *
 * <h3>用例按职责分三组</h3>
 * <ol>
 *   <li><b>字面相关组</b>：查询与知识条目共享业务实词，是当前内存字符召回必须达到的基线；</li>
 *   <li><b>同义改写组</b>：口语化/低词面重合表达，诚实记录字符重合度检索的短板，作为接入向量检索与重排后的验收标尺；</li>
 *   <li><b>知识盲区探针</b>：语料库中完全不存在的话题，记录当前无最低分阈值实现下的噪声召回现状。</li>
 * </ol>
 *
 * @author owlzhangfq@gmail.com
 */
class RagRetrievalQualityTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static RagEvalDataset dataset;
    private static InMemoryKeywordKnowledge knowledge;

    @BeforeAll
    static void setUpKnowledge() throws Exception {
        try (InputStream in = new ClassPathResource("eval/rag-retrieval-eval-cases.json").getInputStream()) {
            dataset = MAPPER.readValue(in, RagEvalDataset.class);
        }
        knowledge = new InMemoryKeywordKnowledge(dataset.topK());
        List<Document> docs = dataset.corpus().stream()
            .map(item -> new Document(new DocumentMetadata(
                TextBlock.builder().text(item.text()).build(), item.id(), item.id() + "-0")))
            .toList();
        knowledge.addDocuments(docs).block();
    }

    @Test
    @DisplayName("打印 RAG 三组检索评测指标（Recall@K / Top1 / MRR）")
    void printRetrievalMetrics() {
        Report literal = evaluate(dataset.literalCases());
        Report semantic = evaluate(dataset.semanticParaphraseCases());
        long oodFalseHits = countOutOfDomainHits();

        System.out.println("[RAG检索·字面相关] " + literal);
        System.out.println("[RAG检索·同义改写] " + semantic);
        System.out.printf("[RAG检索·盲区噪声] 返回非空=%d/%d%n",
            oodFalseHits, dataset.outOfDomainProbes().size());
    }

    @Test
    @DisplayName("字面相关知识查询达到高召回与排序基线")
    void literalQueries_shouldMeetRecallAndMrrBaseline() {
        Report report = evaluate(dataset.literalCases());

        assertTrue(report.recall() >= 1.0,
            "字面相关查询 Recall@" + dataset.topK() + " 应达到 1.00：" + report);
        assertTrue(report.mrr() >= 0.90,
            "字面相关查询 MRR 不应低于 0.90：" + report);
    }

    /**
     * 同义改写组现状记录：字符重合度检索在口语同义改写上存在漏召回与错排。
     *
     * <p><b>如果哪天这条探针变红</b>，说明检索实现已升级为语义向量/混合重排并把同义改写组全部 Top1 命中，
     * 届时应把本组升级为正式门禁要求，而不是调回断言。</p>
     */
    @Test
    @DisplayName("同义改写查询存在排序/召回短板（现状记录，待向量/混合检索补齐）")
    void semanticParaphraseQueries_documentLexicalLimitation() {
        Report report = evaluate(dataset.semanticParaphraseCases());

        assertTrue(report.top1() < 1.0,
            "同义改写组已全部 Top1 命中——若已接入向量/混合检索，请升级为正式门禁断言：" + report);
    }

    /**
     * 知识盲区探针：当前 {@link InMemoryKeywordKnowledge} 只过滤 {@code score > 0}，没有最低相关性阈值，
     * 遇到语料外问题时仍会因为共享单字返回无关文档。
     */
    @Test
    @DisplayName("知识盲区无阈值时存在噪声召回（现状记录，待相关性阈值补齐）")
    void outOfDomainQueries_documentNoThresholdNoise() {
        assertFalse(dataset.outOfDomainProbes().isEmpty());
        long noisyHits = countOutOfDomainHits();

        assertTrue(noisyHits > 0,
            "盲区探针已全部返回空——若已为检索补齐相关性阈值过滤，请改为断言盲区零噪声命中");
    }

    private long countOutOfDomainHits() {
        RetrieveConfig config = RetrieveConfig.builder().limit(dataset.topK()).build();
        return dataset.outOfDomainProbes().stream()
            .filter(p -> {
                List<Document> hits = knowledge.retrieve(p.query(), config).block();
                return hits != null && !hits.isEmpty();
            })
            .count();
    }

    private Report evaluate(List<RagQueryCase> cases) {
        RetrieveConfig config = RetrieveConfig.builder().limit(dataset.topK()).build();
        int recalled = 0;
        int top1 = 0;
        double reciprocalRankSum = 0.0;
        List<String> misses = new ArrayList<>();

        for (RagQueryCase c : cases) {
            List<Document> hits = knowledge.retrieve(c.query(), config).block();
            List<String> hitIds = hits == null ? List.of() : hits.stream()
                .map(d -> d.getMetadata().getDocId())
                .toList();
            int rank = hitIds.indexOf(c.expectedDocId());
            if (rank >= 0) {
                recalled++;
                if (rank == 0) {
                    top1++;
                }
                reciprocalRankSum += 1.0 / (rank + 1);
            } else {
                misses.add(c.id() + "(" + c.query() + " -> got=" + hitIds + ")");
            }
        }
        int total = cases.size();
        return new Report(
            total == 0 ? 0.0 : (double) recalled / total,
            total == 0 ? 0.0 : (double) top1 / total,
            total == 0 ? 0.0 : reciprocalRankSum / total,
            total, misses);
    }

    private record Report(double recall, double top1, double mrr, int total, List<String> misses) {

        @Override
        public String toString() {
            return String.format("Recall@%d=%.2f Top1=%.2f MRR=%.2f (共 %d 条)%s",
                dataset.topK(), recall, top1, mrr, total, misses.isEmpty() ? "" : " 未召回：" + misses);
        }
    }

    private record RagEvalDataset(
        int topK,
        List<CorpusDoc> corpus,
        List<RagQueryCase> literalCases,
        List<RagQueryCase> semanticParaphraseCases,
        List<OutOfDomainProbe> outOfDomainProbes
    ) {
    }

    private record CorpusDoc(String id, String text) {
    }

    private record RagQueryCase(String id, String query, String expectedDocId) {
    }

    private record OutOfDomainProbe(String id, String query, String note) {
    }
}
