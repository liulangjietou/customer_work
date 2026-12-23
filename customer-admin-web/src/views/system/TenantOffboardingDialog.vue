<script setup lang="ts">
import { computed, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  applyTenantErase,
  confirmTenantArchiveDelivery,
  downloadTenantArchive,
  getTenantOffboarding,
  retryTenantOffboarding,
  startTenantArchive,
  type TenantOffboardingVO,
  type TenantVO,
} from '@/api/tenant'
import CrudLoadState from '@/components/CrudLoadState.vue'
import { useQueryState } from '@/composables/useQueryState'
import { useRowMutation } from '@/composables/useRowMutation'

const STATUS_LABELS: Record<string, { text: string; type: 'success' | 'warning' | 'info' | 'danger' }> = {
  ARCHIVING: { text: '归档中', type: 'warning' },
  ARCHIVE_FAILED: { text: '归档失败', type: 'danger' },
  ARCHIVED: { text: '已归档', type: 'success' },
  ARCHIVE_STALE: { text: '归档后数据有变化，未擦除', type: 'danger' },
  ARCHIVE_EXPIRED: { text: '归档已到期', type: 'info' },
  ERASING: { text: '擦除中', type: 'warning' },
  ERASE_FAILED: { text: '擦除失败', type: 'danger' },
  ERASED: { text: '已擦除', type: 'success' },
}
const DISPOSITION_LABELS: Record<string, string> = {
  ERASE: '归档后擦除',
  RETAIN: '归档并保留',
  ERASE_ONLY: '只擦除',
}
const STORE_LABELS: Record<string, string> = {
  'admin-db': '后台库',
  'customer-work-db': '客服端库',
  objects: '文件',
  'runtime-state': '会话与缓存',
  published: '已发布配置',
}
const REARCHIVABLE = ['ARCHIVE_FAILED', 'ARCHIVED', 'ARCHIVE_STALE', 'ARCHIVE_EXPIRED']

const visible = ref(false)
const tenant = ref<TenantVO | null>(null)
const customerSha256 = ref('')
const { data, loading, loaded, error, load, reset } = useQueryState<TenantOffboardingVO | null>(
  () => getTenantOffboarding(tenant.value!.id),
  () => null,
)
const offboardMutation = useRowMutation<number>('tenant:offboard')
const downloadMutation = useRowMutation<number>('tenant:archive-download')

const status = computed(() => (data.value ? STATUS_LABELS[data.value.status] : undefined))
const pending = computed(() => !!tenant.value && offboardMutation.isPending(tenant.value.id))
const failed = computed(() => ['ARCHIVE_FAILED', 'ERASE_FAILED'].includes(data.value?.status ?? ''))
const canRearchive = computed(() => REARCHIVABLE.includes(data.value?.status ?? ''))

function open(row: TenantVO) {
  reset()
  customerSha256.value = ''
  tenant.value = row
  visible.value = true
  void load()
}

/** 对话框可能在请求返回前切换到另一个租户，刷新前先确认仍是同一个。 */
async function mutate(write: (id: number, isCurrent: () => boolean) => Promise<unknown>, success: string) {
  const id = tenant.value!.id
  await offboardMutation.run(id, isCurrent => write(id, isCurrent), async () => {
    ElMessage.success(success)
    if (tenant.value?.id === id) await load()
  })
}

function handleArchive() {
  const replacing = !!data.value
  return mutate(async (id, isCurrent) => {
    if (replacing) {
      await ElMessageBox.confirm('重新归档后，之前的归档包立即作废，客户需要重新接收并核对。', '重新归档', { type: 'warning' })
    }
    if (isCurrent()) await startTenantArchive(id)
  }, '已开始归档')
}

function handleDownload() {
  const row = tenant.value!
  return downloadMutation.run(row.id, () => downloadTenantArchive(row.id, `${row.tenantCode}-archive.zip`), async () => {
    if (tenant.value?.id === row.id) await load()
  })
}

function handleDelivery() {
  const sha256 = customerSha256.value.trim()
  return mutate(id => confirmTenantArchiveDelivery(id, sha256), '已确认客户收到完整归档')
}

function handleErase() {
  return mutate(async (id, isCurrent) => {
    const { value } = await ElMessageBox.prompt(
      `将永久删除租户「${tenant.value!.tenantName}」的业务数据，不能恢复。提交后需另一名管理员复核才会执行。`,
      '申请擦除',
      {
        type: 'warning',
        confirmButtonText: '提交复核',
        inputPlaceholder: '请填写擦除依据，如合同或客户确认函编号',
        inputValidator: text => (!!text?.trim() && text.trim().length <= 500) || '请填写 500 字以内的擦除依据',
      },
    )
    if (isCurrent()) await applyTenantErase(id, value.trim())
  }, '已提交，等待另一名管理员复核')
}

function handleRetry() {
  return mutate(id => retryTenantOffboarding(id), '已重新开始')
}

function saveReceipt() {
  const url = URL.createObjectURL(new Blob([data.value!.receiptJson!], { type: 'application/json' }))
  const link = document.createElement('a')
  link.href = url
  link.download = `${tenant.value!.tenantCode}-erase-receipt.json`
  link.click()
  URL.revokeObjectURL(url)
}

function formatTime(ms: number | null) {
  return ms ? new Date(ms).toLocaleString('zh-CN', { hour12: false }) : '—'
}
function formatBytes(bytes: number | null) {
  if (bytes === null) return '—'
  return bytes < 1024 * 1024 ? `${(bytes / 1024).toFixed(1)} KB` : `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

defineExpose({ open })
</script>

<template>
  <el-dialog v-model="visible" :title="`归档与擦除 · ${tenant?.tenantName ?? ''}`" width="min(860px, calc(100vw - 24px))">
    <div v-loading="loading" class="offboarding">
      <CrudLoadState :error="error" :has-stale-data="!!data" :loading="loading" @retry="load" />

      <template v-if="loaded && !data">
        <p>先把租户数据打包交付给客户，客户核对无误后才能申请擦除。归档只读取数据，不会删除任何内容。</p>
        <el-button v-permission="'tenant:offboard'" type="primary" :loading="pending" @click="handleArchive">开始归档</el-button>
      </template>

      <template v-else-if="data">
        <el-alert v-if="data.lastError" :title="data.lastError" type="error" :closable="false" show-icon />

        <el-descriptions :column="1" border>
          <el-descriptions-item label="状态">
            <el-tag :type="status?.type ?? 'info'">{{ status?.text ?? data.status }}</el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="发起">{{ data.requestedByName ?? '—' }}，{{ formatTime(data.createdAtMs) }}</el-descriptions-item>
          <template v-if="data.archiveSha256">
            <el-descriptions-item label="归档包">
              {{ formatBytes(data.archiveBytes) }}，{{ data.archiveAvailable ? `可下载至 ${formatTime(data.archiveExpiresAtMs)}` : '已不可下载' }}
            </el-descriptions-item>
            <el-descriptions-item label="SHA-256"><code>{{ data.archiveSha256 }}</code></el-descriptions-item>
            <el-descriptions-item label="下载记录">
              {{ data.downloadCount ? `${data.downloadCount} 次，最近 ${formatTime(data.lastDownloadedAtMs)}` : '尚未下载' }}
            </el-descriptions-item>
            <el-descriptions-item label="客户确认">
              {{ data.deliveredAtMs ? `${data.deliveredByName ?? '—'}，${formatTime(data.deliveredAtMs)}` : '尚未确认' }}
            </el-descriptions-item>
          </template>
          <template v-if="data.erasedAtMs">
            <el-descriptions-item label="擦除完成">{{ formatTime(data.erasedAtMs) }}</el-descriptions-item>
            <el-descriptions-item label="回执 SHA-256"><code>{{ data.receiptSha256 }}</code></el-descriptions-item>
          </template>
        </el-descriptions>

        <div v-if="data.status === 'ARCHIVED' && !data.deliveredAtMs" v-permission="'tenant:offboard'" class="delivery-form">
          <el-input v-model="customerSha256" aria-label="客户报回的 SHA-256" placeholder="填写客户对收到的文件计算出的 SHA-256" clearable />
          <el-button type="primary" :disabled="!customerSha256.trim()" :loading="pending" @click="handleDelivery">核对并确认交付</el-button>
        </div>

        <el-alert v-if="data.eraseBlockers.length" title="暂时不能申请擦除" type="info" :closable="false">
          <ul class="blockers"><li v-for="reason in data.eraseBlockers" :key="reason">{{ reason }}</li></ul>
        </el-alert>

        <div class="actions">
          <el-button v-if="data.archiveAvailable" v-permission="'tenant:archive-download'" :loading="downloadMutation.isPending(tenant!.id)" @click="handleDownload">下载归档</el-button>
          <el-button v-if="data.receiptJson" @click="saveReceipt">下载回执</el-button>
          <el-button v-if="failed" v-permission="'tenant:offboard'" type="primary" :loading="pending" @click="handleRetry">重试</el-button>
          <el-button v-if="canRearchive" v-permission="'tenant:offboard'" :loading="pending" @click="handleArchive">重新归档</el-button>
          <el-button v-if="data.status === 'ARCHIVED'" v-permission="'tenant:offboard'" type="danger" :disabled="data.eraseBlockers.length > 0" :loading="pending" @click="handleErase">申请擦除</el-button>
        </div>

        <el-table v-if="data.items.length" :data="data.items" size="small" max-height="320">
          <el-table-column label="位置" width="110">
            <template #default="{ row }">{{ STORE_LABELS[row.storeName] ?? row.storeName }}</template>
          </el-table-column>
          <el-table-column prop="itemName" label="数据项" min-width="190" />
          <el-table-column label="处理方式" width="110">
            <template #default="{ row }">{{ DISPOSITION_LABELS[row.disposition] ?? row.disposition }}</template>
          </el-table-column>
          <el-table-column label="归档数量" width="90" align="right">
            <template #default="{ row }">{{ row.archivedCount ?? '—' }}</template>
          </el-table-column>
          <el-table-column label="擦除后剩余" width="100" align="right">
            <template #default="{ row }">{{ row.residualCount ?? '—' }}</template>
          </el-table-column>
          <el-table-column label="说明" min-width="180">
            <template #default="{ row }">{{ row.note ?? '' }}</template>
          </el-table-column>
        </el-table>
      </template>
    </div>
    <template #footer>
      <el-button @click="visible = false">关闭</el-button>
      <el-button :loading="loading" @click="load">刷新</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.offboarding {
  display: grid;
  gap: 16px;
  min-height: 80px;
  overflow-wrap: anywhere;
}

.offboarding > * {
  min-width: 0;
}

.delivery-form,
.actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.delivery-form > .el-input {
  flex: 1 1 280px;
}

.actions > .el-button {
  margin-left: 0;
}

.blockers {
  margin: 0;
  padding-left: 18px;
}
</style>
