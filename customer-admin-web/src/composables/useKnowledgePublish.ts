import { ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { checkKnowledgePublish, fetchKnowledgeProjections, publishKnowledgeVersion } from '@/api/knowledgeBase'
import type { KnowledgeBaseVersionVO, KnowledgeProjectionVO } from '@/types/api'

export type PublishState = 'SERVING' | 'REPLACED' | 'STOPPED' | 'NEVER' | 'UNKNOWN'

/** 分片量说明；读不到时如实说明，不能让运营以为没有超出。 */
async function capacityNote(knowledgeBaseId: number, versionId: number) {
  try {
    const { publicChunkCount, scanLimit, level } = await checkKnowledgePublish(knowledgeBaseId, versionId)
    const count = `客户可检索 ${publicChunkCount} 个分片，单次检索最多扫描 ${scanLimit} 个。`
    if (level === 'OVER_LIMIT') return `${count}已超出上限，靠后的内容客户检索不到，请先拆分知识库或精简文档。`
    if (level === 'NEAR_LIMIT') return `${count}已接近上限，继续增加内容会检索不全。`
    return count
  } catch {
    return '未能读取分片量，暂时无法确认是否超出单次检索上限。'
  }
}

/** 知识库版本发布到客服端的状态与操作。 */
export function useKnowledgePublish(currentKnowledgeBaseId: () => number | null) {
  const projections = ref<Map<number, KnowledgeProjectionVO>>(new Map())
  /** 状态读取失败时不能显示成“未发布”，否则运营会以为客服端没有这份知识。 */
  const statusFailed = ref(false)
  const statusLoaded = ref(false)
  const publishingId = ref<number | null>(null)
  let requestId = 0

  function reset() {
    requestId += 1
    projections.value = new Map()
    statusFailed.value = false
    statusLoaded.value = false
    publishingId.value = null
  }

  async function loadStatus() {
    const knowledgeBaseId = currentKnowledgeBaseId()
    if (knowledgeBaseId == null) return
    const current = ++requestId
    try {
      const rows = await fetchKnowledgeProjections(knowledgeBaseId)
      if (current !== requestId) return
      projections.value = new Map(rows.map((row) => [row.versionId, row]))
      statusFailed.value = false
      statusLoaded.value = true
    } catch {
      if (current === requestId) statusFailed.value = true
    }
  }

  function stateOf(versionId: number): PublishState {
    if (statusFailed.value || !statusLoaded.value) return 'UNKNOWN'
    const projection = projections.value.get(versionId)
    if (!projection) return 'NEVER'
    if (projection.status === 'BLOCKED') return 'STOPPED'
    return projection.serving ? 'SERVING' : 'REPLACED'
  }

  async function publish(version: KnowledgeBaseVersionVO, knowledgeBaseName: string) {
    const knowledgeBaseId = currentKnowledgeBaseId()
    if (knowledgeBaseId == null || publishingId.value != null) return
    publishingId.value = version.id
    const capacity = await capacityNote(knowledgeBaseId, version.id)
    if (currentKnowledgeBaseId() !== knowledgeBaseId) return
    publishingId.value = null
    try {
      await ElMessageBox.confirm(
        `客服检索「${knowledgeBaseName}」时将改用 v${version.versionNo}，其他版本不再参与检索。只有公开文档对客户可见。${capacity}`,
        `发布 v${version.versionNo} 到客服端`,
        { type: 'warning', confirmButtonText: '发布', cancelButtonText: '取消' },
      )
    } catch {
      return
    }
    // 确认框打开期间可能已切到别的知识库，不能把旧版本发布出去。
    if (currentKnowledgeBaseId() !== knowledgeBaseId) return
    publishingId.value = version.id
    try {
      const result = await publishKnowledgeVersion(knowledgeBaseId, version.id)
      if (result.publicChunkCount === 0) {
        ElMessage.warning(`v${version.versionNo} 已发布，但没有客户可见的内容，请检查知识库状态和文档公开范围`)
      } else if (result.skippedChunkCount > 0) {
        ElMessage.warning(
          `v${version.versionNo} 已发布，${result.skippedChunkCount} 个分片缺少向量未写入，请重新同步后再发布`,
        )
      } else {
        ElMessage.success(`v${version.versionNo} 已发布，客户可检索 ${result.publicChunkCount} 个分片`)
      }
    } catch {
      // 请求层已提示原因；目标版本此时可能已被封锁，下面重新读取真实状态。
    } finally {
      if (currentKnowledgeBaseId() === knowledgeBaseId) {
        publishingId.value = null
        await loadStatus()
      }
    }
  }

  return { statusFailed, publishingId, reset, loadStatus, stateOf, publish }
}
