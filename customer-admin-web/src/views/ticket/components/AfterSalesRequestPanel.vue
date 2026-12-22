<script setup lang="ts">
import { ref } from 'vue'
import { approveAfterSalesRequest, completeAfterSalesRequest, denyAfterSalesRequest, pageAfterSalesRequests } from '@/api/after-sales'
import {
  REQUEST_STATUS_LABELS,
  REQUEST_TYPE_LABELS,
  formatAfterSalesTime,
  statusTag,
  type AfterSalesPageQuery,
  type AfterSalesRequestVO,
  type AfterSalesType,
} from '@/types/after-sales'
import { usePagedList } from '@/composables/usePagedList'
import { useAuthStore } from '@/store/auth'
import CrudLoadState from '@/components/CrudLoadState.vue'
import AfterSalesActionDialog, { type AfterSalesAction } from './AfterSalesActionDialog.vue'

const emit = defineEmits<{ changed: [] }>()
const auth = useAuthStore()
const action = ref<AfterSalesAction | null>(null)

const { loading, loadError, list, total, query, loadList, handleSearch } = usePagedList<
  AfterSalesRequestVO, AfterSalesPageQuery
>({
  // 默认只看待处理，打开页面就是当前要做的事。
  initQuery: () => ({ type: '', status: 'PENDING', orderId: '', pageNum: 1, pageSize: 10 }),
  page: async (params) => {
    const result = await pageAfterSalesRequests(params)
    return { list: result.items, total: result.total }
  },
})

const PERMISSION = 'after-sales:handle'
const COMPLETE_EFFECTS: Record<AfterSalesType, string> = {
  REFUND: '请先核实款项已经付出，登记后用户查询进度会看到已完成。',
  RETURN: '请先核实退回的商品已验收，登记后用户查询进度会看到已完成。',
  EXCHANGE: '请先核实新商品已发出，登记后用户查询进度会看到已完成。',
}

function describe(row: AfterSalesRequestVO) {
  return `${REQUEST_TYPE_LABELS[row.type] ?? row.type}申请 ${row.refundNo} · 订单 ${row.orderId}`
}

function openApprove(row: AfterSalesRequestVO) {
  action.value = {
    title: '通过申请', target: describe(row), confirmText: '确认通过', permission: PERMISSION,
    effect: '通过后进入待完成，实际处理完再登记完成。',
    noteLabel: '处理说明（选填）',
    submit: ({ note }) => approveAfterSalesRequest(row.refundNo, note),
  }
}

function openDeny(row: AfterSalesRequestVO) {
  action.value = {
    title: '拒绝申请', target: describe(row), confirmText: '确认拒绝', permission: PERMISSION, danger: true,
    effect: '拒绝后不能再改为通过，用户需要重新申请。',
    noteLabel: '拒绝原因', noteRequired: true,
    submit: ({ note }) => denyAfterSalesRequest(row.refundNo, note),
  }
}

function openComplete(row: AfterSalesRequestVO) {
  action.value = {
    title: '登记已完成', target: describe(row), confirmText: '确认完成', permission: PERMISSION,
    effect: COMPLETE_EFFECTS[row.type] ?? COMPLETE_EFFECTS.REFUND,
    noteLabel: '处理说明（选填）',
    submit: ({ note }) => completeAfterSalesRequest(row.refundNo, note),
  }
}

function handleDone() {
  void loadList()
  emit('changed')
}

defineExpose({ reload: loadList })
void loadList()
</script>

<template>
  <div class="after-sales-panel">
    <div class="toolbar">
      <el-input v-model="query.orderId" aria-label="订单号" placeholder="订单号" clearable
        @keyup.enter="handleSearch" @clear="handleSearch" />
      <el-select v-model="query.type" aria-label="申请类型" placeholder="全部类型" clearable @change="handleSearch">
        <el-option v-for="(label, value) in REQUEST_TYPE_LABELS" :key="value" :value="value" :label="label" />
      </el-select>
      <el-select v-model="query.status" aria-label="处理状态" placeholder="全部状态" clearable @change="handleSearch">
        <el-option v-for="(label, value) in REQUEST_STATUS_LABELS" :key="value" :value="value" :label="label" />
      </el-select>
      <el-button type="primary" @click="handleSearch">查询</el-button>
    </div>
    <CrudLoadState :error="loadError" :has-stale-data="list.length > 0" :loading="loading" @retry="loadList" />
    <el-table v-loading="loading" :data="list"
      :empty-text="loading ? '正在加载…' : loadError ? '暂时无法加载' : '暂无售后申请'">
      <el-table-column label="订单 / 申请单号" min-width="190">
        <template #default="{ row }: { row: AfterSalesRequestVO }">
          <div class="primary-text">{{ row.orderId }}</div>
          <div class="sub-text">{{ row.refundNo }}</div>
        </template>
      </el-table-column>
      <el-table-column label="类型" width="80">
        <template #default="{ row }: { row: AfterSalesRequestVO }">
          {{ REQUEST_TYPE_LABELS[row.type] ?? row.type }}
        </template>
      </el-table-column>
      <el-table-column label="申请内容" min-width="180">
        <template #default="{ row }: { row: AfterSalesRequestVO }">
          <div>{{ row.reason || '-' }}</div>
          <div v-if="row.newSpec" class="sub-text">换为：{{ row.newSpec }}</div>
          <div v-if="row.amount" class="sub-text">金额：{{ row.amount }}</div>
        </template>
      </el-table-column>
      <el-table-column label="状态" width="130">
        <template #default="{ row }: { row: AfterSalesRequestVO }">
          <el-tag :type="statusTag(row.status)" size="small">{{ REQUEST_STATUS_LABELS[row.status] ?? row.status }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="申请时间" width="170">
        <template #default="{ row }: { row: AfterSalesRequestVO }">
          {{ formatAfterSalesTime(row.createdAtMs) }}
        </template>
      </el-table-column>
      <el-table-column label="处理记录" min-width="170">
        <template #default="{ row }: { row: AfterSalesRequestVO }">
          <template v-if="row.operator">
            <div>{{ row.operator === 'system' ? '系统' : row.operator }} · {{ formatAfterSalesTime(row.handledAtMs) }}</div>
            <div v-if="row.handleNote" class="sub-text">{{ row.handleNote }}</div>
          </template>
          <span v-else>-</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="160" fixed="right">
        <template #default="{ row }: { row: AfterSalesRequestVO }">
          <span v-if="row.approvalId" class="sub-text">在退款审批中处理</span>
          <template v-else-if="auth.hasPermission(PERMISSION)">
            <template v-if="row.status === 'PENDING'">
              <el-button link type="primary" @click="openApprove(row)">通过</el-button>
              <el-button link type="danger" @click="openDeny(row)">拒绝</el-button>
            </template>
            <el-button v-else-if="row.status === 'APPROVED'" link type="primary" @click="openComplete(row)">登记完成</el-button>
            <span v-else class="sub-text">无需操作</span>
          </template>
          <span v-else class="sub-text">仅可查看</span>
        </template>
      </el-table-column>
    </el-table>
    <el-pagination v-model:current-page="query.pageNum" v-model:page-size="query.pageSize" :total="total"
      layout="total, prev, pager, next" class="pagination" @current-change="loadList" />
    <AfterSalesActionDialog :action="action" @close="action = null" @done="handleDone" />
  </div>
</template>

<style scoped src="./after-sales-panel.css"></style>
