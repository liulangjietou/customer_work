<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import { useAuthStore } from '@/store/auth'
import { useAfterSalesSummary } from '@/composables/useAfterSalesSummary'
import type { AfterSalesSummary } from '@/types/after-sales'
import RefundApprovalPanel from './components/RefundApprovalPanel.vue'
import AfterSalesRequestPanel from './components/AfterSalesRequestPanel.vue'
import InvoiceRequestPanel from './components/InvoiceRequestPanel.vue'

const auth = useAuthStore()
const canView = computed(() => !!auth.token && auth.hasPermission('after-sales:view'))
const activeTab = ref<keyof AfterSalesSummary>('approvals')
const approvalPanel = ref<InstanceType<typeof RefundApprovalPanel>>()
const requestPanel = ref<InstanceType<typeof AfterSalesRequestPanel>>()
const invoicePanel = ref<InstanceType<typeof InvoiceRequestPanel>>()

const { summary, failed, refresh } = useAfterSalesSummary((kinds) => {
  // 有新待办时更新对应列表；已打开的处理弹窗不受影响。
  if (kinds.includes('approvals')) void approvalPanel.value?.reload()
  if (kinds.includes('requests')) void requestPanel.value?.reload()
  if (kinds.includes('invoices')) void invoicePanel.value?.reload()
})

watch(canView, (value) => {
  if (value) void refresh()
}, { immediate: true })
</script>

<template>
  <div class="page after-sales-management">
    <el-card>
      <el-alert v-if="!canView" title="暂无售后处理查看权限" type="info" :closable="false" show-icon />
      <template v-else>
        <el-alert v-if="failed" class="summary-error" type="warning" :closable="false" show-icon
          title="待办数量暂时无法更新，请以列表内容为准" />
        <el-tabs v-model="activeTab">
          <el-tab-pane name="approvals">
            <template #label>退款审批<el-badge class="pending-badge" :value="summary?.approvals" :max="99" :hidden="!summary?.approvals" /></template>
            <RefundApprovalPanel ref="approvalPanel" @changed="refresh" />
          </el-tab-pane>
          <el-tab-pane name="requests" lazy>
            <template #label>售后申请<el-badge class="pending-badge" :value="summary?.requests" :max="99" :hidden="!summary?.requests" /></template>
            <AfterSalesRequestPanel ref="requestPanel" @changed="refresh" />
          </el-tab-pane>
          <el-tab-pane name="invoices" lazy>
            <template #label>发票申请<el-badge class="pending-badge" :value="summary?.invoices" :max="99" :hidden="!summary?.invoices" /></template>
            <InvoiceRequestPanel ref="invoicePanel" @changed="refresh" />
          </el-tab-pane>
        </el-tabs>
      </template>
    </el-card>
  </div>
</template>

<style scoped>
.summary-error {
  margin-bottom: 14px;
}

.pending-badge {
  margin-left: 6px;
  vertical-align: middle;
}
</style>
