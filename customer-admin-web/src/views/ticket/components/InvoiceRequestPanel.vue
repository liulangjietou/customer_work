<script setup lang="ts">
import { ref } from 'vue'
import { issueInvoice, pageInvoiceRequests, rejectInvoice } from '@/api/after-sales'
import {
  INVOICE_STATUS_LABELS,
  formatAfterSalesTime,
  statusTag,
  type AfterSalesPageQuery,
  type InvoiceRequestVO,
} from '@/types/after-sales'
import { usePagedList } from '@/composables/usePagedList'
import { useAuthStore } from '@/store/auth'
import CrudLoadState from '@/components/CrudLoadState.vue'
import AfterSalesActionDialog, { type AfterSalesAction } from './AfterSalesActionDialog.vue'

const emit = defineEmits<{ changed: [] }>()
const auth = useAuthStore()
const action = ref<AfterSalesAction | null>(null)

const { loading, loadError, list, total, query, loadList, handleSearch } = usePagedList<
  InvoiceRequestVO, AfterSalesPageQuery
>({
  // 默认只看待处理，打开页面就是当前要做的事。
  initQuery: () => ({ status: 'PENDING', orderId: '', pageNum: 1, pageSize: 10 }),
  page: async (params) => {
    const result = await pageInvoiceRequests(params)
    return { list: result.items, total: result.total }
  },
})

const PERMISSION = 'after-sales:handle'

function describe(row: InvoiceRequestVO) {
  return `订单 ${row.orderId} · 抬头 ${row.invoiceTitle || '未填写'}`
}

function openIssue(row: InvoiceRequestVO) {
  action.value = {
    title: '登记已开票', target: describe(row), confirmText: '确认已开票', permission: PERMISSION,
    effect: '只登记开票结果，不会自动开票。登记后用户查询进度会看到已开具。',
    needInvoiceNo: true, noteLabel: '处理说明（选填）',
    submit: ({ invoiceNo, note }) => issueInvoice(row.id, invoiceNo, note),
  }
}

function openReject(row: InvoiceRequestVO) {
  action.value = {
    title: '驳回开票申请', target: describe(row), confirmText: '确认驳回', permission: PERMISSION, danger: true,
    effect: '驳回后不能再登记开票，用户需要重新申请。',
    noteLabel: '驳回原因', noteRequired: true,
    submit: ({ note }) => rejectInvoice(row.id, note),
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
      <el-select v-model="query.status" aria-label="处理状态" placeholder="全部状态" clearable @change="handleSearch">
        <el-option v-for="(label, value) in INVOICE_STATUS_LABELS" :key="value" :value="value" :label="label" />
      </el-select>
      <el-button type="primary" @click="handleSearch">查询</el-button>
    </div>
    <CrudLoadState :error="loadError" :has-stale-data="list.length > 0" :loading="loading" @retry="loadList" />
    <el-table v-loading="loading" :data="list"
      :empty-text="loading ? '正在加载…' : loadError ? '暂时无法加载' : '暂无发票申请'">
      <el-table-column prop="orderId" label="订单" min-width="160" class-name="primary-column" show-overflow-tooltip />
      <el-table-column prop="invoiceTitle" label="发票抬头" min-width="180" show-overflow-tooltip />
      <el-table-column label="状态" width="100">
        <template #default="{ row }: { row: InvoiceRequestVO }">
          <el-tag :type="statusTag(row.status)" size="small">{{ INVOICE_STATUS_LABELS[row.status] ?? row.status }}</el-tag>
        </template>
      </el-table-column>
      <el-table-column label="发票号码" min-width="140">
        <template #default="{ row }: { row: InvoiceRequestVO }">
          {{ row.invoiceNo || '-' }}
        </template>
      </el-table-column>
      <el-table-column label="申请时间" width="170">
        <template #default="{ row }: { row: InvoiceRequestVO }">
          {{ formatAfterSalesTime(row.createdAtMs) }}
        </template>
      </el-table-column>
      <el-table-column label="处理记录" min-width="170">
        <template #default="{ row }: { row: InvoiceRequestVO }">
          <template v-if="row.operator">
            <div>{{ row.operator === 'system' ? '系统' : row.operator }} · {{ formatAfterSalesTime(row.handledAtMs) }}</div>
            <div v-if="row.handleNote" class="sub-text">{{ row.handleNote }}</div>
          </template>
          <span v-else>-</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="160" fixed="right">
        <template #default="{ row }: { row: InvoiceRequestVO }">
          <template v-if="auth.hasPermission(PERMISSION)">
            <template v-if="row.status === 'PENDING'">
              <el-button link type="primary" @click="openIssue(row)">登记开票</el-button>
              <el-button link type="danger" @click="openReject(row)">驳回</el-button>
            </template>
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
