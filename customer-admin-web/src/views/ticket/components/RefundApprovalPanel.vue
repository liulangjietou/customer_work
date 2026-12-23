<script setup lang="ts">
import { ref } from 'vue'
import { approveRefund, confirmRefundPaid, denyRefund, pageRefundApprovals, syncRefundOrder } from '@/api/after-sales'
import {
  APPROVAL_FILTER_LABELS,
  APPROVAL_STATUS_LABELS,
  awaitsOrderSync,
  canConfirmPayout,
  formatAfterSalesTime,
  payoutState,
  statusTag,
  type AfterSalesPageQuery,
  type RefundApprovalVO,
} from '@/types/after-sales'
import { usePagedList } from '@/composables/usePagedList'
import { useAuthStore } from '@/store/auth'
import CrudLoadState from '@/components/CrudLoadState.vue'
import AfterSalesActionDialog, { type AfterSalesAction } from './AfterSalesActionDialog.vue'

const emit = defineEmits<{ changed: [] }>()
const auth = useAuthStore()
const action = ref<AfterSalesAction | null>(null)

const { loading, loadError, list, total, query, loadList, handleSearch } = usePagedList<
  RefundApprovalVO, AfterSalesPageQuery
>({
  // 默认只看待处理，打开页面就是当前要做的事。
  initQuery: () => ({ status: 'PENDING', orderId: '', pageNum: 1, pageSize: 10 }),
  page: async (params) => {
    const result = await pageRefundApprovals(params)
    return { list: result.items, total: result.total }
  },
})

const PERMISSION = 'after-sales:approve'

function describe(row: RefundApprovalVO) {
  return `订单 ${row.orderId || '未填写'} · 退款金额 ${row.amount || '未填写'}`
}

function openApprove(row: RefundApprovalVO) {
  action.value = {
    title: '通过退款', target: describe(row), confirmText: '确认通过', permission: PERMISSION,
    effect: '通过后，已接入自动付款的会立即付款；未接入的由财务线下付款，再回到这里登记。',
    noteLabel: '审批说明（选填）',
    submit: ({ note }) => approveRefund(row.id, note),
  }
}

function openDeny(row: RefundApprovalVO) {
  action.value = {
    title: '拒绝退款', target: describe(row), confirmText: '确认拒绝', permission: PERMISSION, danger: true,
    effect: '拒绝后不能再改为通过，用户需要重新申请。',
    noteLabel: '拒绝原因', noteRequired: true,
    submit: ({ note }) => denyRefund(row.id, note),
  }
}

function openConfirmPaid(row: RefundApprovalVO) {
  action.value = {
    title: '登记已付款', target: describe(row), confirmText: '确认已付款', permission: PERMISSION,
    effect: '只登记结果，不会发起付款。请先核实款项确实已经付出，登记后系统不再自动付款。',
    submit: () => confirmRefundPaid(row.id),
  }
}

function openSync(row: RefundApprovalVO) {
  action.value = {
    title: '更新售后工单', target: describe(row), confirmText: '重新更新', permission: PERMISSION,
    effect: '只把“已付款”写回售后工单，不会再次付款。如果提示状态不一致，请先核对付款记录和工单。',
    submit: () => syncRefundOrder(row.id),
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
        <el-option v-for="(label, value) in APPROVAL_FILTER_LABELS" :key="value" :value="value" :label="label" />
      </el-select>
      <el-button type="primary" @click="handleSearch">查询</el-button>
    </div>
    <CrudLoadState :error="loadError" :has-stale-data="list.length > 0" :loading="loading" @retry="loadList" />
    <el-table v-loading="loading" :data="list"
      :empty-text="loading ? '正在加载…' : loadError ? '暂时无法加载' : '暂无退款审批'">
      <el-table-column label="订单 / 退款单号" min-width="190">
        <template #default="{ row }: { row: RefundApprovalVO }">
          <div class="primary-text">{{ row.orderId || '未填写' }}</div>
          <div class="sub-text">{{ row.refundNo || row.id }}</div>
        </template>
      </el-table-column>
      <el-table-column label="金额" width="110">
        <template #default="{ row }: { row: RefundApprovalVO }">
          {{ row.amount || '未填写' }}
        </template>
      </el-table-column>
      <el-table-column prop="reason" label="退款原因" min-width="160" show-overflow-tooltip />
      <el-table-column label="状态" width="130">
        <template #default="{ row }: { row: RefundApprovalVO }">
          <el-tag :type="statusTag(row.status)" size="small">{{ APPROVAL_STATUS_LABELS[row.status] ?? row.status }}</el-tag>
          <div v-if="payoutState(row)" class="payout">
            <el-tag :type="payoutState(row)!.tag" size="small" effect="plain">{{ payoutState(row)!.label }}</el-tag>
          </div>
          <div v-if="awaitsOrderSync(row)" class="payout">
            <el-tag type="warning" size="small" effect="plain">工单待更新</el-tag>
          </div>
          <div v-if="row.executionStatus === 'EXECUTE_FAILED' && row.executionFailureReason" class="sub-text">
            {{ row.executionFailureReason }}
          </div>
        </template>
      </el-table-column>
      <el-table-column label="申请时间" width="170">
        <template #default="{ row }: { row: RefundApprovalVO }">
          {{ formatAfterSalesTime(row.createdAtMs) }}
        </template>
      </el-table-column>
      <el-table-column label="处理记录" min-width="170">
        <template #default="{ row }: { row: RefundApprovalVO }">
          <template v-if="row.operator">
            <div>{{ row.operator === 'system' ? '系统' : row.operator }} · {{ formatAfterSalesTime(row.decidedAtMs) }}</div>
            <div v-if="row.decisionNote" class="sub-text">{{ row.decisionNote }}</div>
          </template>
          <span v-else>-</span>
        </template>
      </el-table-column>
      <el-table-column label="操作" width="160" fixed="right">
        <template #default="{ row }: { row: RefundApprovalVO }">
          <template v-if="auth.hasPermission(PERMISSION)">
            <template v-if="row.status === 'PENDING'">
              <el-button link type="primary" @click="openApprove(row)">通过</el-button>
              <el-button link type="danger" @click="openDeny(row)">拒绝</el-button>
            </template>
            <el-button v-else-if="canConfirmPayout(row)" link type="primary" @click="openConfirmPaid(row)">
              登记已付款
            </el-button>
            <el-button v-else-if="awaitsOrderSync(row)" link type="primary" @click="openSync(row)">
              更新工单
            </el-button>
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
