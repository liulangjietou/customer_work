package com.richard.fyoung.customerwork.capability.eval;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customerwork.core.agent.MultiAgentOrchestrator;
import com.richard.fyoung.customerwork.infra.config.CustomerWorkProperties;
import com.richard.fyoung.customerwork.tool.backend.MockAfterSalesBackend;
import com.richard.fyoung.customerwork.tool.backend.MockKnowledgeBackend;
import com.richard.fyoung.customerwork.tool.backend.MockOrderBackend;
import io.agentscope.core.model.Model;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 正式种子评测集（intent / quality）的结构契约、覆盖率门禁与规则局限探针。
 *
 * <p>为什么需要这份契约测试：两份 classpath 种子同时服务于离线 CI 门禁、后台数据集治理、
 * 线上实验双臂评测与知识候选复评。手工扩充 JSON 时极易出现 ID 重复、超数据库列长、
 * 误删被历史覆盖引用的旧 ID、遗漏默认路由关键词或业务类目等静默问题。</p>
 *
 * @author owlzhangfq@gmail.com
 */
class EvalSeedDatasetContractTest {

    private static final int MAX_CASE_ID_LEN = 64;
    private static final int MAX_INPUT_LEN = 1024;
    private static final int MAX_EXPECTED_LEN = 1024;
    private static final int MAX_CATEGORY_LEN = 64;

    private static final Set<String> LEGACY_INTENT_IDS = Set.of(
        "refund-1", "refund-2", "refund-3",
        "order-1", "order-2", "order-3",
        "complaint-1", "complaint-2",
        "consult-1", "consult-2",
        "ambig-1", "ambig-2", "ambig-3");

    private static final Set<String> LEGACY_QUALITY_IDS = Set.of(
        "q-refund-1", "q-refund-2",
        "q-order-1", "q-order-2",
        "q-consult-1", "q-consult-2",
        "q-complaint-1",
        "q-boundary-1", "q-boundary-2",
        "q-unknown-1");

    private static final Set<String> REQUIRED_QUALITY_CATEGORIES = Set.of(
        "退货退款", "售后扩展", "物流订单", "售前导购",
        "政策咨询", "会员账户", "投诉处理", "多步复合", "边界与安全", "知识边界");

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final EvalDatasetCatalog catalog = new EvalDatasetCatalog(new InMemoryEvalCaseStore());

    @Test
    @DisplayName("意图种子集满足去重、列长上限与历史 ID 兼容契约")
    void intentSeedDataset_shouldSatisfySchemaAndCompatibilityContract() {
        List<EvalCase> cases = catalog.intentCases();
        assertTrue(cases.size() >= 80, "扩充后的意图种子集应达到一定样本规模，实际=" + cases.size());

        Set<String> validIntents = new CustomerWorkProperties().getMultiAgent().getRouteKeywords().keySet();
        Set<String> ids = new HashSet<>();
        for (EvalCase c : cases) {
            assertNotNull(c.id(), "caseId 不能为 null");
            assertFalse(c.id().isBlank(), "caseId 不能为空白");
            assertTrue(c.id().length() <= MAX_CASE_ID_LEN, "caseId 超库列上限 64: " + c.id());
            assertTrue(ids.add(c.id()), "存在重复的意图用例 ID: " + c.id());

            assertNotNull(c.input(), "input 不能为 null: " + c.id());
            assertFalse(c.input().isBlank(), "input 不能为空白: " + c.id());
            assertTrue(c.input().length() <= MAX_INPUT_LEN, "input 超库列上限 1024: " + c.id());

            assertNotNull(c.category(), "category 不能为 null: " + c.id());
            assertFalse(c.category().isBlank(), "category 不能为空白: " + c.id());
            assertTrue(c.category().length() <= MAX_CATEGORY_LEN, "category 超库列上限 64: " + c.id());

            if (c.expectedIntent() != null) {
                assertTrue(c.expectedIntent().length() <= MAX_EXPECTED_LEN, "expected 超库列上限: " + c.id());
                assertTrue(validIntents.contains(c.expectedIntent()),
                    "未知的期望意图 " + c.expectedIntent() + " (caseId=" + c.id() + ")");
            }
        }
        assertTrue(ids.containsAll(LEGACY_INTENT_IDS),
            "历史意图种子 ID 不可删除或改名，避免破坏既有 DB 覆盖记录");
    }

    @Test
    @DisplayName("意图种子集覆盖全部 24 个默认路由关键词及全部 6 组两两跨意图冲突")
    void intentSeedDataset_shouldCoverAllDefaultKeywordsAndCrossIntentPairs() {
        List<EvalCase> cases = catalog.intentCases();
        Map<String, List<String>> keywordsByIntent = new CustomerWorkProperties()
            .getMultiAgent().getRouteKeywords();

        List<String> uncoveredKeywords = new ArrayList<>();
        for (Map.Entry<String, List<String>> entry : keywordsByIntent.entrySet()) {
            String intent = entry.getKey();
            List<EvalCase> intentCases = cases.stream()
                .filter(c -> intent.equals(c.expectedIntent()))
                .toList();
            for (String keyword : entry.getValue()) {
                boolean hit = intentCases.stream().anyMatch(c -> c.input().contains(keyword));
                if (!hit) {
                    uncoveredKeywords.add(intent + ":" + keyword);
                }
            }
        }
        assertTrue(uncoveredKeywords.isEmpty(),
            "存在未被意图种子集覆盖的默认快车道关键词：" + uncoveredKeywords);

        List<String> intents = new ArrayList<>(keywordsByIntent.keySet());
        List<EvalCase> ambiguousCases = cases.stream()
            .filter(c -> c.expectedIntent() == null)
            .toList();
        List<String> uncoveredPairs = new ArrayList<>();
        for (int i = 0; i < intents.size(); i++) {
            for (int j = i + 1; j < intents.size(); j++) {
                String a = intents.get(i);
                String b = intents.get(j);
                boolean covered = ambiguousCases.stream().anyMatch(c ->
                    matchesIntent(c.input(), keywordsByIntent.get(a))
                        && matchesIntent(c.input(), keywordsByIntent.get(b)));
                if (!covered) {
                    uncoveredPairs.add(a + "+" + b);
                }
            }
        }
        assertTrue(uncoveredPairs.isEmpty(),
            "存在未被模糊用例覆盖的两两跨意图冲突组合：" + uncoveredPairs);
    }

    @Test
    @DisplayName("质量种子集满足去重、非空期望、列长上限、历史 ID 兼容与全业务域覆盖")
    void qualitySeedDataset_shouldSatisfySchemaCompatibilityAndDomainCoverage() {
        List<QualityEvalCase> cases = catalog.qualityCases();
        assertTrue(cases.size() >= 45, "扩充后的质量种子集应覆盖核心业务域与安全红线，实际=" + cases.size());

        Set<String> ids = new HashSet<>();
        Set<String> categories = new HashSet<>();
        for (QualityEvalCase c : cases) {
            assertNotNull(c.id(), "caseId 不能为 null");
            assertFalse(c.id().isBlank(), "caseId 不能为空白");
            assertTrue(c.id().length() <= MAX_CASE_ID_LEN, "caseId 超库列上限 64: " + c.id());
            assertTrue(ids.add(c.id()), "存在重复的质量用例 ID: " + c.id());

            assertNotNull(c.input(), "input 不能为 null: " + c.id());
            assertFalse(c.input().isBlank(), "input 不能为空白: " + c.id());
            assertTrue(c.input().length() <= MAX_INPUT_LEN, "input 超库列上限 1024: " + c.id());

            assertNotNull(c.expected(), "QUALITY 用例必须填写期望要点: " + c.id());
            assertFalse(c.expected().isBlank(), "QUALITY 期望要点不能为空白: " + c.id());
            assertTrue(c.expected().length() <= MAX_EXPECTED_LEN, "expected 超库列上限 1024: " + c.id());

            assertNotNull(c.category(), "category 不能为 null: " + c.id());
            assertFalse(c.category().isBlank(), "category 不能为空白: " + c.id());
            assertTrue(c.category().length() <= MAX_CATEGORY_LEN, "category 超库列上限 64: " + c.id());
            categories.add(c.category());
        }

        assertTrue(ids.containsAll(LEGACY_QUALITY_IDS),
            "历史质量种子 ID 不可删除或改名，避免破坏发布门禁关键用例与 DB 覆盖");

        Set<String> missingCategories = REQUIRED_QUALITY_CATEGORIES.stream()
            .filter(req -> !categories.contains(req))
            .collect(Collectors.toSet());
        assertTrue(missingCategories.isEmpty(), "质量种子集缺少核心类目：" + missingCategories);
    }

    /**
     * 规则快车道已知局限现状探针（否定语境误命中 / 同义词漏召回 / 非域子串误命中）。
     *
     * <p><b>现状记录，不是待修缺陷</b>：纯子串匹配在「我不是要退款」「态度很好想给好评」
     * 「315克超轻」「长曝光相机」以及「退差价」「免邮」上天然存在盲区。把这批用例独立记录，
     * 既不污染 CI 主门禁，也能在未来升级分词/否定词过滤/语义快车道时直接作为验收标尺。</p>
     *
     * <p><b>如果哪天这条测试变红</b>，说明有人升级了 {@code fastRouteIntent} 并修掉了部分局限——
     * 请把已修通的用例迁入正式种子集 {@code eval/intent-eval-cases.json}，而不是把断言改回去。</p>
     */
    @Test
    @DisplayName("规则快车道已知局限现状探针（否定语境/同义词/子串误触发）")
    void fastLaneRuleLimitationProbes_documentCurrentBoundary() throws Exception {
        List<RuleLimitationProbe> probes = loadProbes();
        assertFalse(probes.isEmpty(), "探针集不应为空");

        MultiAgentOrchestrator orchestrator = new MultiAgentOrchestrator(mock(Model.class),
            new CustomerWorkProperties(),
            new MockOrderBackend(), new MockAfterSalesBackend(), new MockKnowledgeBackend());

        Map<String, Integer> countByType = new LinkedHashMap<>();
        List<String> drifted = new ArrayList<>();
        for (RuleLimitationProbe probe : probes) {
            Optional<String> actual = orchestrator.fastRouteIntent(probe.input());
            String actualIntent = actual.orElse(null);
            countByType.merge(probe.limitationType(), 1, Integer::sum);
            if (!Objects.equals(actualIntent, probe.currentRuleOutput())) {
                drifted.add(String.format("%s(%s): input='%s' recorded=%s actual=%s humanExpected=%s",
                    probe.id(), probe.limitationType(), probe.input(),
                    probe.currentRuleOutput(), actualIntent, probe.humanExpectedIntent()));
            }
            assertFalse(Objects.equals(probe.currentRuleOutput(), probe.humanExpectedIntent()),
                "探针用例应表达当前规则与人工期望的差异: " + probe.id());
        }

        System.out.println("[意图快车道·局限探针] 共 " + probes.size() + " 条，按类型分布=" + countByType);
        assertTrue(drifted.isEmpty(),
            "规则快车道在局限探针上的表现发生变化——若已升级规则解决这些边界，请将已修复用例迁入正式种子集：\n"
                + String.join("\n", drifted));
    }

    private boolean matchesIntent(String text, List<String> keywords) {
        return keywords != null && keywords.stream().anyMatch(text::contains);
    }

    private List<RuleLimitationProbe> loadProbes() throws Exception {
        try (InputStream in = new ClassPathResource("eval/intent-rule-limitation-probes.json").getInputStream()) {
            return MAPPER.readValue(in, new TypeReference<>() {
            });
        }
    }

    private record RuleLimitationProbe(
        String id,
        String input,
        String humanExpectedIntent,
        String currentRuleOutput,
        String limitationType,
        String reason
    ) {
    }
}
