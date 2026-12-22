<script setup lang="ts">
import { computed, ref } from 'vue'
import { getTenantAccessDelivery, type TenantAccessDeliveryVO, type TenantVO } from '@/api/tenant'
import CrudLoadState from '@/components/CrudLoadState.vue'
import { useQueryState } from '@/composables/useQueryState'

const OPERATION_LABELS: Record<string, string> = {
  PROVISION: '开通租户',
  EXPIRY_CHANGE: '调整到期时间',
  STATUS_CHANGE: '冻结或恢复',
  SESSION_REVOKE: '强制下线',
  OFFBOARD: '退租',
}
const STATUS_LABELS: Record<string, { text: string; type: 'success' | 'warning' | 'info' | 'danger' }> = {
  PENDING: { text: '等待下发', type: 'warning' },
  PROCESSING: { text: '下发中', type: 'warning' },
  PUBLISHED: { text: '已下发', type: 'success' },
  SUPERSEDED: { text: '已被后续变更取代', type: 'info' },
  FAILED: { text: '下发失败', type: 'danger' },
}
const STEP_LABELS: Record<string, string> = {
  NOT_REQUIRED: '本次无需处理',
  EPOCH_ENFORCED: '旧登录已失效',
  COMPLETED: '已完成',
}

const visible = ref(false)
const tenant = ref<TenantVO | null>(null)
const { data, loading, loaded, error, load, reset } = useQueryState<TenantAccessDeliveryVO | null>(
  () => getTenantAccessDelivery(tenant.value!.id),
  () => null,
)
const status = computed(() => (data.value ? STATUS_LABELS[data.value.status] : undefined))

function open(row: TenantVO) {
  reset()
  tenant.value = row
  visible.value = true
  void load()
}
function formatTime(ms: number | null) {
  return ms ? new Date(ms).toLocaleString('zh-CN', { hour12: false }) : '—'
}

defineExpose({ open })
</script>

<template>
  <el-dialog v-model="visible" :title="`下发状态 · ${tenant?.tenantName ?? ''}`" width="min(520px, calc(100vw - 24px))">
    <div v-loading="loading" class="delivery">
      <CrudLoadState :error="error" :has-stale-data="!!data" :loading="loading" @retry="load" />
      <p v-if="loaded && !data">这个租户还没有下发记录。</p>
      <el-descriptions v-else-if="data" :column="1" border>
        <el-descriptions-item label="最近操作">{{ OPERATION_LABELS[data.operation] ?? data.operation }}</el-descriptions-item>
        <el-descriptions-item label="下发到客服端">
          <el-tag :type="status?.type ?? 'info'">{{ status?.text ?? data.status }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="后台登录">{{ STEP_LABELS[data.sessionRevocationStatus] ?? data.sessionRevocationStatus }}</el-descriptions-item>
        <el-descriptions-item label="停用渠道">
          {{ STEP_LABELS[data.channelDisableStatus] ?? data.channelDisableStatus
          }}<template v-if="data.channelsDisabledCount">（{{ data.channelsDisabledCount }} 个）</template>
        </el-descriptions-item>
        <el-descriptions-item label="发起时间">{{ formatTime(data.createdAtMs) }}</el-descriptions-item>
        <el-descriptions-item label="下发时间">{{ formatTime(data.publishedAtMs) }}</el-descriptions-item>
        <el-descriptions-item v-if="data.lastError" label="失败原因">{{ data.lastError }}（已尝试 {{ data.attempts }} 次）</el-descriptions-item>
      </el-descriptions>
    </div>
    <template #footer>
      <el-button @click="visible = false">关闭</el-button>
      <el-button :loading="loading" @click="load">刷新</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.delivery {
  min-height: 80px;
  overflow-wrap: anywhere;
}
</style>
