package com.richard.fyoung.customerwork.tool.backend.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.richard.fyoung.customerwork.core.support.QueryTerms;
import com.richard.fyoung.customerwork.tool.backend.KnowledgeRecallPolicy;
import com.richard.fyoung.customerwork.tool.backend.entity.KnowledgeCandidateDO;
import com.richard.fyoung.customerwork.tool.backend.entity.KnowledgeDO;
import org.apache.ibatis.annotations.Param;

import java.util.Collection;
import java.util.List;
import java.util.Set;

/**
 * 知识库 FAQ Mapper（由 {@code @MapperScan} 扫描绑定，不加 {@code @Mapper}）。
 *
 * <p>仅关键词召回的多列匹配写在 XML 中。</p>
 * @author owlzhangfq@gmail.com
 */
public interface KnowledgeMapper extends BaseMapper<KnowledgeDO> {

    /** 按用户问法检索正式条目，规则见 {@link KnowledgeRecallPolicy}。 */
    default List<KnowledgeDO> search(String q) {
        Set<String> terms = QueryTerms.extractKeyTerms(q);
        return terms.isEmpty() ? List.of()
            : KnowledgeRecallPolicy.select(q, terms.size(), selectCandidates(terms));
    }

    /** 至少命中一个检索词的正式条目。 */
    List<KnowledgeCandidateDO> selectCandidates(@Param("terms") Collection<String> terms);

    /** 冻结当前受信租户的 FAQ；二进制租户条件始终有效，不依赖租户插件开关。 */
    @InterceptorIgnore(tenantLine = "true")
    List<KnowledgeDO> snapshotForTenant(@Param("tenantId") String tenantId);

    /**
     * 仅从调用方已冻结的 JSON 数据检索，不访问正式表，也不产生知识缺口统计。
     * 本方法自身也必须标注：默认方法未标注时，MyBatis-Plus 会用空策略盖掉内部方法上的标注。
     */
    @InterceptorIgnore(tenantLine = "true")
    default List<KnowledgeDO> searchSnapshot(String q, String snapshotJson) {
        // 即使问题拆不出检索词也要执行一次：损坏的快照必须报错，不能被当成"没查到"
        Set<String> terms = QueryTerms.extractKeyTerms(q);
        List<KnowledgeCandidateDO> candidates = selectSnapshotCandidates(terms, snapshotJson);
        return terms.isEmpty() ? List.of() : KnowledgeRecallPolicy.select(q, terms.size(), candidates);
    }

    /** 至少命中一个检索词的快照条目。 */
    @InterceptorIgnore(tenantLine = "true")
    List<KnowledgeCandidateDO> selectSnapshotCandidates(@Param("terms") Collection<String> terms,
                                                        @Param("snapshotJson") String snapshotJson);
}
