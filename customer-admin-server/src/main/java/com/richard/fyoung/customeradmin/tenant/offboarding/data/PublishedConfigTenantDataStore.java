package com.richard.fyoung.customeradmin.tenant.offboarding.data;

import com.richard.fyoung.customeradmin.tenant.offboarding.TenantDataDisposition;
import com.richard.fyoung.customerwork.data.skill.storage.SkillContentPublisher;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 已发布到外部目标的副本：Nacos 运行时配置与技能正文。
 * 权威内容在后台库并随库归档，这里只擦除。租户访问快照不在其中——客户端靠它拒绝已退租的租户。
 */
public class PublishedConfigTenantDataStore implements TenantDataStore {

    public static final String NAME = "published";

    /** 删除该租户的 Nacos 运行时配置并读回，返回仍存在的数量。 */
    @FunctionalInterface
    public interface RuntimeConfigRemover {
        long remove(String tenantId) throws Exception;
    }

    private final RuntimeConfigRemover runtimeConfigRemover;
    private final Function<String, List<String>> skillCodes;
    private final List<SkillContentPublisher> skillPublishers;

    /** @param runtimeConfigRemover 未启用 Nacos 发布时为空 */
    public PublishedConfigTenantDataStore(RuntimeConfigRemover runtimeConfigRemover,
                                          Function<String, List<String>> skillCodes,
                                          List<SkillContentPublisher> skillPublishers) {
        this.runtimeConfigRemover = runtimeConfigRemover;
        this.skillCodes = skillCodes;
        this.skillPublishers = skillPublishers;
    }

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public List<TenantDataItem> archive(String tenantId, TenantArchiveSink sink, Runnable checkpoint) {
        return List.of();
    }

    @Override
    public List<TenantDataResidual> erase(String tenantId, Runnable checkpoint) throws Exception {
        List<TenantDataResidual> residuals = new ArrayList<>();
        if (runtimeConfigRemover != null) {
            checkpoint.run();
            residuals.add(new TenantDataResidual(NAME, "nacos-runtime-config", TenantDataDisposition.ERASE_ONLY,
                runtimeConfigRemover.remove(tenantId), "正文见 admin-db/ai_config_version.jsonl"));
        }
        List<String> codes = skillCodes.apply(tenantId);
        if (codes.isEmpty()) {
            return residuals;
        }
        for (SkillContentPublisher publisher : skillPublishers) {
            for (String code : codes) {
                checkpoint.run();
                publisher.remove(code);
            }
            residuals.add(new TenantDataResidual(NAME, "skill-" + publisher.target().name().toLowerCase(),
                TenantDataDisposition.ERASE_ONLY, null,
                "发布目标已返回删除成功，未逐个读回；正文见 admin-db/ai_skill_version_file.jsonl"));
        }
        return residuals;
    }

    @Override
    public List<String> uncovered() {
        return runtimeConfigRemover == null
            ? List.of("后台未启用 Nacos 运行时配置发布，未检查 Nacos") : List.of();
    }
}
