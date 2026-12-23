import { request } from './request'
import type {
  KnowledgeBaseOption,
  KnowledgeBaseSaveRequest,
  KnowledgeBaseTestResult,
  KnowledgeBaseVersionVO,
  KnowledgeProjectionResult,
  KnowledgeProjectionVO,
  KnowledgePublishCheckVO,
  KnowledgeVersionDocumentVO,
  KnowledgeDocumentPreviewVO,
  KnowledgeDocumentRevisionVO,
  KnowledgeSourceSaveRequest,
  KnowledgeSourceVO,
  KnowledgeSyncRequest,
  KnowledgeSyncRunVO,
  KnowledgeBaseVO,
  PageQuery,
  PageResult,
} from '@/types/api'

/** 保存/测试连通性专用超时：后端会同步实测 RAG 服务连通性，远慢于普通 CRUD（对齐 LLM_TIMEOUT_MS 同类取舍）。 */
export const KNOWLEDGE_BASE_TIMEOUT_MS = 60000

export function pageKnowledgeBases(query: PageQuery) {
  return request<PageResult<KnowledgeBaseVO>>({ url: '/aiconfig/knowledge-base/page', method: 'get', params: query })
}

export function createKnowledgeBase(data: KnowledgeBaseSaveRequest) {
  return request<void>({ url: '/aiconfig/knowledge-base', method: 'post', data, timeout: KNOWLEDGE_BASE_TIMEOUT_MS })
}

export function updateKnowledgeBase(id: number, data: KnowledgeBaseSaveRequest) {
  return request<void>({ url: `/aiconfig/knowledge-base/${id}`, method: 'put', data, timeout: KNOWLEDGE_BASE_TIMEOUT_MS })
}

export function deleteKnowledgeBase(id: number) {
  return request<void>({ url: `/aiconfig/knowledge-base/${id}`, method: 'delete' })
}

export function testKnowledgeBaseConnectivity(id: number) {
  return request<KnowledgeBaseTestResult>({
    url: `/aiconfig/knowledge-base/${id}/test-connectivity`,
    method: 'post',
    timeout: KNOWLEDGE_BASE_TIMEOUT_MS,
  })
}

export function updateKnowledgeBaseStatus(id: number, status: number) {
  return request<void>({ url: `/aiconfig/knowledge-base/${id}/status`, method: 'put', params: { status } })
}

/** 智能体表单知识库多选下拉项：仅启用且测试通过的知识库。 */
export function fetchKnowledgeBaseOptions() {
  return request<KnowledgeBaseOption[]>({ url: '/aiconfig/knowledge-base/options', method: 'get' })
}

export function fetchKnowledgeBaseVersions(id: number) {
  return request<KnowledgeBaseVersionVO[]>({ url: `/aiconfig/knowledge-base/${id}/versions`, method: 'get' })
}

/** 发布状态存于客服端库，读取失败由版本列表就地说明，不影响版本记录。 */
export function fetchKnowledgeProjections(id: number) {
  return request<KnowledgeProjectionVO[]>({
    url: `/aiconfig/knowledge-base/${id}/projections`, method: 'get', suppressErrorMessage: true,
  })
}

/** 读取失败由发布确认框就地说明，不弹全局错误。 */
export function checkKnowledgePublish(knowledgeBaseId: number, versionId: number) {
  return request<KnowledgePublishCheckVO>({
    url: `/aiconfig/knowledge-base/${knowledgeBaseId}/versions/${versionId}/publish-check`,
    method: 'get', suppressErrorMessage: true,
  })
}

export function publishKnowledgeVersion(knowledgeBaseId: number, versionId: number) {
  return request<KnowledgeProjectionResult>({
    url: `/aiconfig/knowledge-base/${knowledgeBaseId}/versions/${versionId}/project`,
    method: 'post', timeout: KNOWLEDGE_BASE_TIMEOUT_MS,
  })
}

/** 元数据与原文分开读取；错误由原文抽屉就地呈现。 */
export function pageKnowledgeVersionDocuments(knowledgeBaseId: number, versionId: number, pageNum: number) {
  return request<PageResult<KnowledgeVersionDocumentVO>>({
    url: `/aiconfig/knowledge-base/${knowledgeBaseId}/versions/${versionId}/documents`,
    method: 'get', params: { pageNum }, suppressErrorMessage: true,
  })
}

export function previewKnowledgeVersionDocument(knowledgeBaseId: number, versionId: number, revisionId: number) {
  return request<KnowledgeDocumentPreviewVO>({
    url: `/aiconfig/knowledge-base/${knowledgeBaseId}/versions/${versionId}/documents/${revisionId}/preview`,
    method: 'get', suppressErrorMessage: true,
  })
}

export function fetchKnowledgeSources(knowledgeBaseId: number) {
  return request<KnowledgeSourceVO[]>({
    url: `/aiconfig/knowledge-base/${knowledgeBaseId}/sources`, method: 'get',
  })
}

export function createKnowledgeSource(knowledgeBaseId: number, data: KnowledgeSourceSaveRequest) {
  return request<number>({
    url: `/aiconfig/knowledge-base/${knowledgeBaseId}/sources`, method: 'post', data,
  })
}

export function updateKnowledgeSource(knowledgeBaseId: number, sourceId: number,
                                      data: KnowledgeSourceSaveRequest) {
  return request<void>({
    url: `/aiconfig/knowledge-base/${knowledgeBaseId}/sources/${sourceId}`, method: 'put', data,
  })
}

export function deleteKnowledgeSource(knowledgeBaseId: number, sourceId: number) {
  return request<void>({
    url: `/aiconfig/knowledge-base/${knowledgeBaseId}/sources/${sourceId}`, method: 'delete',
  })
}

export function syncKnowledgeSource(knowledgeBaseId: number, sourceId: number,
                                    data: KnowledgeSyncRequest) {
  return request<KnowledgeSyncRunVO>({
    url: `/aiconfig/knowledge-base/${knowledgeBaseId}/sources/${sourceId}/sync`,
    method: 'post', data, timeout: KNOWLEDGE_BASE_TIMEOUT_MS,
  })
}

export function fetchKnowledgeSyncRuns(knowledgeBaseId: number, sourceId: number) {
  return request<KnowledgeSyncRunVO[]>({
    url: `/aiconfig/knowledge-base/${knowledgeBaseId}/sources/${sourceId}/sync-runs`, method: 'get',
  })
}

export function fetchKnowledgeDocumentLineage(knowledgeBaseId: number, sourceId: number,
                                              externalId: string) {
  return request<KnowledgeDocumentRevisionVO[]>({
    url: `/aiconfig/knowledge-base/${knowledgeBaseId}/sources/${sourceId}/documents/lineage`,
    method: 'get', params: { externalId },
  })
}
