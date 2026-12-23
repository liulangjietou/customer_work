package com.richard.fyoung.customeradmin.improvement.mapper;

import java.util.List;
import com.baomidou.mybatisplus.annotation.InterceptorIgnore;
import com.richard.fyoung.customeradmin.improvement.jdbc.ImprovementSourceFact;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;

/** 客服库原始信号与发布 revision 曝光事实查询；SQL 显式携带 tenant_id。 */
public interface ImprovementSignalMapper {

    @InterceptorIgnore(tenantLine = "1")
    @Select("""
        SELECT question_hash AS source_key, question, question_hash AS signal_hash,
               miss_count AS signal_count, NULL AS eval_case_id
        FROM cw_knowledge_gap
        WHERE BINARY tenant_id = BINARY #{tenantId} AND BINARY scope_id = BINARY #{tenantId}
          AND BINARY question_hash = BINARY #{sourceKey}
        LIMIT 1
        """)
    ImprovementSourceFact findKnowledgeGap(@Param("tenantId") String tenantId,
                                            @Param("sourceKey") String sourceKey);

    @InterceptorIgnore(tenantLine = "1")
    @Select("""
        SELECT id AS source_key, user_input AS question, signal_hash,
               (SELECT COUNT(*) FROM cw_badcase matched
                 WHERE matched.tenant_id = source.tenant_id
                   AND matched.signal_hash = source.signal_hash) AS signal_count,
               adopted_eval_case_id AS eval_case_id
        FROM cw_badcase source
        WHERE source.tenant_id = #{tenantId} AND source.id = #{sourceKey}
        LIMIT 1
        """)
    ImprovementSourceFact findBadcase(@Param("tenantId") String tenantId,
                                      @Param("sourceKey") String sourceKey);

    /** 新版本在窗口内真实回答目标问题的次数；哈希口径与 cw_badcase.signal_hash 一致。 */
    @InterceptorIgnore(tenantLine = "1")
    @Select("""
        SELECT COUNT(*) FROM cw_agent_call_log
        WHERE tenant_id = #{tenantId} AND CAST(tenant_id AS BINARY) = CAST(#{tenantId} AS BINARY)
          AND runtime_revision = #{revision}
          AND start_time >= #{startMs} AND start_time < #{endMs}
          AND session_type = 'CHAT'
          AND SHA2(LEFT(TRIM(question), 500), 256) = #{signalHash}
        """)
    long badcaseExposures(@Param("tenantId") String tenantId, @Param("signalHash") String signalHash,
                          @Param("revision") String revision,
                          @Param("startMs") long startMs, @Param("endMs") long endMs);

    /**
     * 上述回答中又被判为不合格的次数。
     *
     * <p>每条反馈先找到它针对的那次回答（同会话、同问题、回答落库前最近的一次调用），再看那次调用
     * 是否属于新版本且落在窗口内。反馈本身也必须在窗口内登记，晚扫描因此得到同样的结果。</p>
     */
    @InterceptorIgnore(tenantLine = "1")
    @Select("""
        SELECT COUNT(DISTINCT answered.id)
        FROM (
            SELECT (SELECT l.id FROM cw_agent_call_log l
                     WHERE l.tenant_id = b.tenant_id AND l.session_id = b.session_id
                       AND l.session_type = 'CHAT'
                       AND l.start_time <= COALESCE(m.created_at_ms, b.created_at_ms)
                       AND SHA2(LEFT(TRIM(l.question), 500), 256) = b.signal_hash
                     ORDER BY l.start_time DESC, l.id DESC LIMIT 1) AS call_id
            FROM cw_badcase b
            LEFT JOIN cw_chat_message m ON m.tenant_id = b.tenant_id
                 AND m.message_id = b.message_id AND m.session_id = b.session_id
            WHERE b.tenant_id = #{tenantId} AND CAST(b.tenant_id AS BINARY) = CAST(#{tenantId} AS BINARY)
              AND b.signal_hash = #{signalHash}
              AND b.created_at_ms >= #{startMs} AND b.created_at_ms < #{endMs}
        ) feedback
        JOIN cw_agent_call_log answered ON answered.id = feedback.call_id
        WHERE answered.tenant_id = #{tenantId} AND CAST(answered.tenant_id AS BINARY) = CAST(#{tenantId} AS BINARY)
          AND answered.runtime_revision = #{revision}
          AND answered.start_time >= #{startMs} AND answered.start_time < #{endMs}
        """)
    long badcaseRecurrences(@Param("tenantId") String tenantId, @Param("signalHash") String signalHash,
                            @Param("revision") String revision,
                            @Param("startMs") long startMs, @Param("endMs") long endMs);

    /**
     * 新版本在窗口内为目标问题检索知识的次数，按检索状态筛选。
     *
     * <p>盲区表只有累计次数，分不出版本和时间，因此改用调用日志里的检索留痕。经工具查询的检索没有这份留痕，
     * 计为没有样本，由调用方判为“无法下结论”。</p>
     *
     * <p>这里不能写成 {@code EXISTS (SELECT ... FROM JSON_TABLE(外层列 ...))}：MySQL 8.0 会把它改写成半连接，
     * 结果恒为空且不报错。</p>
     */
    @InterceptorIgnore(tenantLine = "1")
    @Select("""
        <script>
        SELECT COUNT(DISTINCT l.id)
        FROM cw_agent_call_log l
        JOIN JSON_TABLE(l.replay_snapshot_json, '$.ragRetrievals[*]' COLUMNS (
            query_hash VARCHAR(64) PATH '$.querySha256',
            retrieval_status VARCHAR(16) PATH '$.status')) r
        WHERE l.tenant_id = #{tenantId} AND CAST(l.tenant_id AS BINARY) = CAST(#{tenantId} AS BINARY)
          AND l.runtime_revision = #{revision}
          AND l.start_time &gt;= #{startMs} AND l.start_time &lt; #{endMs}
          AND l.session_type = 'CHAT'
          AND r.query_hash = #{signalHash}
          AND r.retrieval_status IN
          <foreach collection="statuses" item="status" open="(" separator="," close=")">#{status}</foreach>
        </script>
        """)
    long knowledgeRetrievals(@Param("tenantId") String tenantId, @Param("signalHash") String signalHash,
                             @Param("revision") String revision,
                             @Param("startMs") long startMs, @Param("endMs") long endMs,
                             @Param("statuses") List<String> statuses);
}
