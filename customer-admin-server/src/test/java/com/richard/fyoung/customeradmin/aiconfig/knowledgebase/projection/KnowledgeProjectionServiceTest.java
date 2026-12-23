package com.richard.fyoung.customeradmin.aiconfig.knowledgebase.projection;

import static org.junit.jupiter.api.Assertions.assertTrue;
import java.util.stream.LongStream;
import com.richard.fyoung.customerwork.data.knowledge.vector.MybatisVectorStore;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.dto.KnowledgePublishCheckVO;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.domain.KnowledgeCapacityLevel;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.dto.KnowledgeProjectionResult;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.entity.AiKnowledgeBase;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.entity.AiKnowledgeBaseVersion;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.entity.AiKnowledgeBaseVersionDocument;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.entity.AiKnowledgeDocument;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.entity.AiKnowledgeDocumentChunk;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.entity.AiKnowledgeDocumentRevision;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.entity.AiKnowledgeSource;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.mapper.AiKnowledgeBaseMapper;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.mapper.AiKnowledgeBaseVersionDocumentMapper;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.mapper.AiKnowledgeBaseVersionMapper;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.mapper.AiKnowledgeDocumentChunkMapper;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.mapper.AiKnowledgeDocumentMapper;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.mapper.AiKnowledgeDocumentRevisionMapper;
import com.richard.fyoung.customeradmin.aiconfig.knowledgebase.mapper.AiKnowledgeSourceMapper;
import com.richard.fyoung.customerwork.data.knowledge.entity.KnowledgeChunkDO;
import com.richard.fyoung.customerwork.data.knowledge.entity.KnowledgeVersionDO;
import com.richard.fyoung.customerwork.data.knowledge.mapper.KnowledgeChunkMapper;
import com.richard.fyoung.customerwork.data.knowledge.mapper.KnowledgeVersionMapper;
import com.richard.fyoung.customerwork.data.knowledge.vector.VectorCodec;
import com.richard.fyoung.customeradmin.common.exception.BizException;
import com.richard.fyoung.customerwork.safety.tenant.TenantContext;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 知识投影测试。
 *
 * <p><b>守的是什么</b>：这一步是把后台知识库接到客服端的唯一通路。它出问题的表现是
 * "后台看着一切正常、客服端查不到"或"查到的是上一版"——两边各自都不报错，极难排查。</p>
 *
 * @author owlzhangfq@gmail.com
 */
class KnowledgeProjectionServiceTest {

    private KnowledgeProjectionGatewayProvider gatewayProvider;
    private KnowledgeChunkMapper cwChunkMapper;
    private KnowledgeVersionMapper cwVersionMapper;
    private AiKnowledgeBaseMapper kbMapper;
    private AiKnowledgeBaseVersionMapper versionMapper;
    private AiKnowledgeBaseVersionDocumentMapper memberMapper;
    private AiKnowledgeDocumentRevisionMapper revisionMapper;
    private AiKnowledgeDocumentChunkMapper chunkMapper;
    private KnowledgeProjectionService service;

    @BeforeEach
    void setUp() {
        TenantContext.set("tenant-a");
        gatewayProvider = mock(KnowledgeProjectionGatewayProvider.class);
        cwChunkMapper = mock(KnowledgeChunkMapper.class);
        cwVersionMapper = mock(KnowledgeVersionMapper.class);
        when(gatewayProvider.get())
            .thenReturn(new KnowledgeProjectionGateway(cwChunkMapper, cwVersionMapper));

        kbMapper = mock(AiKnowledgeBaseMapper.class);
        versionMapper = mock(AiKnowledgeBaseVersionMapper.class);
        memberMapper = mock(AiKnowledgeBaseVersionDocumentMapper.class);
        revisionMapper = mock(AiKnowledgeDocumentRevisionMapper.class);
        chunkMapper = mock(AiKnowledgeDocumentChunkMapper.class);

        AiKnowledgeBase kb = new AiKnowledgeBase();
        kb.setId(7L);
        kb.setStatus(1);
        kb.setDeleted(0);
        kb.setKbName("售后FAQ");
        when(kbMapper.selectByIdForUpdate(7L)).thenReturn(kb);

        AiKnowledgeBaseVersion version = new AiKnowledgeBaseVersion();
        version.setId(70L);
        version.setTenantId("tenant-a");
        version.setVersionNo(3);
        version.setKnowledgeBaseId(7L);
        version.setTopN(5);
        version.setScoreThreshold(new BigDecimal("0.25"));
        when(versionMapper.selectById(70L)).thenReturn(version);

        AiKnowledgeBaseVersionDocument member = new AiKnowledgeBaseVersionDocument();
        member.setKnowledgeBaseVersionId(70L);
        member.setTenantId("tenant-a");
        member.setSourceId(8L);
        member.setDocumentRevisionId(700L);
        member.setExternalId("doc-a");
        when(memberMapper.selectList(any())).thenReturn(List.of(member));

        AiKnowledgeDocumentRevision revision = new AiKnowledgeDocumentRevision();
        revision.setId(700L);
        revision.setTenantId("tenant-a");
        revision.setDocumentId(20L);
        revision.setSourceId(8L);
        revision.setOperation("UPSERT");
        revision.setContent("原始文档");
        revision.setAclMode("PUBLIC");
        when(revisionMapper.selectBatchIds(any())).thenReturn(List.of(revision));

        var documents = mock(AiKnowledgeDocumentMapper.class);
        var document = new AiKnowledgeDocument();
        document.setId(20L);
        document.setTenantId("tenant-a");
        document.setKnowledgeBaseId(7L);
        document.setSourceId(8L);
        document.setExternalId("doc-a");
        document.setCurrentRevisionId(700L);
        document.setDeleted(0);
        when(documents.selectBatchIds(any())).thenReturn(List.of(document));
        var sources = mock(AiKnowledgeSourceMapper.class);
        var source = new AiKnowledgeSource();
        source.setId(8L);
        source.setTenantId("tenant-a");
        source.setKnowledgeBaseId(7L);
        source.setStatus(1);
        source.setDeleted(0);
        when(sources.selectBatchIds(any())).thenReturn(List.of(source));
        when(cwChunkMapper.upsertProjection(any())).thenAnswer(invocation -> {
            invocation.<KnowledgeChunkDO>getArgument(0).setId(100L);
            return 1;
        });
        service = new KnowledgeProjectionService(gatewayProvider,
            new KnowledgeProjectionAccessGuard(kbMapper, gatewayProvider), versionMapper,
            memberMapper, revisionMapper, chunkMapper, documents, sources, new ObjectMapper());
    }

    @AfterEach
    void clearTenant() {
        TenantContext.clear();
    }

    private AiKnowledgeDocumentChunk sourceChunk(long id, String embeddingJson) {
        AiKnowledgeDocumentChunk c = new AiKnowledgeDocumentChunk();
        c.setId(id);
        c.setTenantId("tenant-a");
        c.setDocumentRevisionId(700L);
        c.setChunkIndex(0);
        c.setContent("七天无理由从签收次日算起");
        c.setEmbedding(embeddingJson);
        return c;
    }

    /** 保留本次分片标识，并清除目标版本中不再存在的分片。 */
    @Test
    @DisplayName("投影后清除该版本多余分片并保留历史引用标识")
    void removesOnlyChunksOutsideCompletedProjection() {
        when(chunkMapper.selectList(any())).thenReturn(List.of(sourceChunk(1L, "[1.0,0.0]")));

        service.project(7L, 70L);

        verify(cwChunkMapper).deleteVersionChunksExcept(70L, List.of(100L));
    }

    @Test
    @DisplayName("向量从 JSON 转成定长 float32 落库")
    void convertsVectorToBinary() {
        when(chunkMapper.selectList(any())).thenReturn(List.of(sourceChunk(1L, "[1.0,0.0]")));

        service.project(7L, 70L);

        ArgumentCaptor<KnowledgeChunkDO> captor = ArgumentCaptor.forClass(KnowledgeChunkDO.class);
        verify(cwChunkMapper).upsertProjection(captor.capture());
        KnowledgeChunkDO written = captor.getValue();
        assertArrayEquals(VectorCodec.encode(new float[]{1.0f, 0.0f}), written.getEmbedding(),
            "向量格式转换要在投影这一步完成——放到检索时每次都转，这次优化就白做了");
        assertEquals(2, written.getDimensions());
        assertEquals("PUBLIC", written.getAclMode(), "ACL 要随分片冗余，检索端没有后台的修订表可 JOIN");
        assertEquals("doc-a", written.getExternalId(), "来源标识要带过去，供回答溯源");
    }

    /**
     * 单条坏数据不该让整次投影失败，但必须留痕。
     *
     * <p>否则"知识库少了几条"没人能查出原因。</p>
     */
    @Test
    @DisplayName("向量缺失或解析失败的分片被跳过，不中断整次投影")
    void skipsChunksWithoutUsableVector() {
        when(chunkMapper.selectList(any())).thenReturn(List.of(
            sourceChunk(1L, "[1.0,0.0]"),
            sourceChunk(2L, null),
            sourceChunk(3L, "not-a-vector")));

        KnowledgeProjectionResult result = service.project(7L, 70L);

        assertEquals(new KnowledgeProjectionResult(1, 1, 2), result, "只有可用向量的那条被写入，跳过的条数要告诉运营");
        verify(cwChunkMapper, times(1)).upsertProjection(any(KnowledgeChunkDO.class));
    }

    @Test
    @DisplayName("版本投影记录带出检索参数与实测维度")
    void writesVersionProjection() {
        when(chunkMapper.selectList(any())).thenReturn(List.of(sourceChunk(1L, "[1.0,0.0,0.5]")));
        when(cwVersionMapper.selectOne(any())).thenReturn(null);

        service.project(7L, 70L);

        ArgumentCaptor<KnowledgeVersionDO> captor = ArgumentCaptor.forClass(KnowledgeVersionDO.class);
        verify(cwVersionMapper).insert(captor.capture());
        KnowledgeVersionDO row = captor.getValue();
        assertEquals(70L, row.getKbVersionId());
        assertEquals("售后FAQ", row.getKbName());
        assertEquals(5, row.getTopN());
        assertEquals(0, new BigDecimal("0.25").compareTo(row.getScoreThreshold()));
        assertEquals(3, row.getDimensions(), "维度取本次投影的实测值——它决定 C 端拿查询向量来比时能不能比");
        assertEquals(1, row.getChunkCount());
    }

    /** 重复投影同一版本时更新而不是插入第二条。 */
    @Test
    @DisplayName("重复投影更新既有版本记录")
    void reprojectionUpdatesExistingVersionRow() {
        when(chunkMapper.selectList(any())).thenReturn(List.of(sourceChunk(1L, "[1.0,0.0]")));
        KnowledgeVersionDO existing = new KnowledgeVersionDO();
        existing.setId(1L);
        existing.setKbVersionId(70L);
        existing.setCreatedAtMs(1L);
        when(cwVersionMapper.selectOne(any())).thenReturn(existing);

        service.project(7L, 70L);

        verify(cwVersionMapper).updateById(any(KnowledgeVersionDO.class));
        verify(cwVersionMapper, times(0)).insert(any(KnowledgeVersionDO.class));
    }

    @Test
    @DisplayName("发布前给出可检索分片量与相对上限的位置")
    void publishCheckReportsCapacity() {
        when(kbMapper.selectById(7L)).thenAnswer(invocation -> kbMapper.selectByIdForUpdate(7L));
        int limit = MybatisVectorStore.MAX_SCANNED_CHUNKS;
        when(chunkMapper.selectCount(any())).thenReturn(100L, limit * 8L / 10, (long) limit, limit + 1L);

        assertEquals(new KnowledgePublishCheckVO(100, limit, KnowledgeCapacityLevel.NORMAL), service.publishCheck(7L, 70L));
        assertEquals(KnowledgeCapacityLevel.NEAR_LIMIT, service.publishCheck(7L, 70L).level());
        assertEquals(KnowledgeCapacityLevel.NEAR_LIMIT, service.publishCheck(7L, 70L).level(), "刚好等于上限仍能扫完");
        assertEquals(KnowledgeCapacityLevel.OVER_LIMIT, service.publishCheck(7L, 70L).level());

        // 停用的知识库发布后对客户不可见，不应再报出分片量
        kbMapper.selectByIdForUpdate(7L).setStatus(0);
        assertEquals(0, service.publishCheck(7L, 70L).publicChunkCount());
        verify(gatewayProvider, times(0)).get();
    }

    @Test
    @DisplayName("大文档集分批读取，每批接着上一批的位置继续")
    void projectsLargeVersionInBatches() {
        List<AiKnowledgeDocumentChunk> first = LongStream.rangeClosed(1, 500)
            .mapToObj(id -> sourceChunk(id, "[1.0,0.0]")).toList();
        when(chunkMapper.selectList(any())).thenReturn(first, List.of(sourceChunk(501L, "[1.0,0.0]")));

        assertEquals(new KnowledgeProjectionResult(501, 501, 0), service.project(7L, 70L));

        ArgumentCaptor<QueryWrapper<AiKnowledgeDocumentChunk>> queries = ArgumentCaptor.captor();
        verify(chunkMapper, times(2)).selectList(queries.capture());
        QueryWrapper<AiKnowledgeDocumentChunk> second = queries.getAllValues().get(1);
        assertTrue(second.getSqlSegment().contains("LIMIT 500"), second.getSqlSegment());
        assertTrue(second.getParamNameValuePairs().containsValue(500L), "第二批从上一批最后一条之后开始");
    }

    @Test
    @DisplayName("版本不属于该知识库时拒绝投影")
    void rejectsMismatchedVersion() {
        AiKnowledgeBaseVersion other = new AiKnowledgeBaseVersion();
        other.setId(71L);
        other.setKnowledgeBaseId(999L);
        when(versionMapper.selectById(71L)).thenReturn(other);

        org.junit.jupiter.api.Assertions.assertThrows(BizException.class,
            () -> service.project(7L, 71L));
        verify(gatewayProvider, times(0)).get();
    }
}
