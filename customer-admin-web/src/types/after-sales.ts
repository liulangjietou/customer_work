// 售后处理台类型，与 admin-server /api/ticket/after-sales/** 契约对应。

type TagType = '' | 'success' | 'warning' | 'danger' | 'info'

export interface AfterSalesSummary {
  approvals: number
  requests: number
  invoices: number
}

export type ApprovalStatus = 'PENDING' | 'APPROVED' | 'DENIED'
export type ExecutionStatus = 'NOT_APPLICABLE' | 'EXECUTING' | 'EXECUTED' | 'EXECUTE_FAILED'
export type WriteBackStatus = 'NONE' | 'PENDING' | 'SYNCED'
export type AfterSalesType = 'REFUND' | 'RETURN' | 'EXCHANGE'
export type AfterSalesStatus = 'PENDING' | 'APPROVED' | 'DENIED' | 'COMPLETED'
export type InvoiceStatus = 'PENDING' | 'ISSUED' | 'REJECTED'

export interface RefundApprovalVO {
  id: string
  refundNo: string | null
  sessionId: string | null
  orderId: string | null
  amount: string | null
  reason: string | null
  status: ApprovalStatus
  operator: string | null
  decisionNote: string | null
  createdAtMs: number
  decidedAtMs: number
  executionStatus: ExecutionStatus
  executionFailureReason: string | null
  executionAttempts: number
  writeBackStatus: WriteBackStatus
}

export interface AfterSalesRequestVO {
  refundNo: string
  orderId: string
  type: AfterSalesType
  status: AfterSalesStatus
  amount: string | null
  reason: string | null
  newSpec: string | null
  operator: string | null
  handleNote: string | null
  createdAtMs: number
  handledAtMs: number
  /** 非空时只能在退款审批中处理。 */
  approvalId: string | null
}

export interface InvoiceRequestVO {
  id: number
  orderId: string
  invoiceTitle: string | null
  status: InvoiceStatus
  invoiceNo: string | null
  operator: string | null
  handleNote: string | null
  createdAtMs: number
  handledAtMs: number
}

export interface AfterSalesPageQuery {
  type?: string
  status?: string
  orderId?: string
  pageNum?: number
  pageSize?: number
}

export interface AfterSalesPage<T> {
  total: number
  items: T[]
}

export const APPROVAL_STATUS_LABELS: Record<ApprovalStatus, string> = {
  PENDING: '待审批',
  APPROVED: '已通过',
  DENIED: '已拒绝',
}

/** 列表筛选项：审批状态之外，单独列出已付款但售后工单还没更新的单据。 */
export const APPROVAL_FILTER_LABELS: Record<string, string> = {
  ...APPROVAL_STATUS_LABELS,
  WRITE_BACK_PENDING: '已付款，工单待更新',
}

export const REQUEST_TYPE_LABELS: Record<AfterSalesType, string> = {
  REFUND: '退款',
  RETURN: '退货',
  EXCHANGE: '换货',
}

export const REQUEST_STATUS_LABELS: Record<AfterSalesStatus, string> = {
  PENDING: '待处理',
  APPROVED: '已通过，待完成',
  DENIED: '已拒绝',
  COMPLETED: '已完成',
}

export const INVOICE_STATUS_LABELS: Record<InvoiceStatus, string> = {
  PENDING: '待开票',
  ISSUED: '已开票',
  REJECTED: '已驳回',
}

const STATUS_TAGS: Record<string, TagType> = {
  PENDING: 'warning',
  APPROVED: '',
  DENIED: 'info',
  REJECTED: 'info',
  COMPLETED: 'success',
  ISSUED: 'success',
}

export function statusTag(status: string): TagType {
  return STATUS_TAGS[status] ?? 'info'
}

/** 审批通过不等于款已付出，付款进展单独展示。 */
export function payoutState(row: RefundApprovalVO): { label: string; tag: TagType } | null {
  if (row.status !== 'APPROVED') return null
  if (row.executionStatus === 'EXECUTED') return { label: '已付款', tag: 'success' }
  if (row.executionStatus === 'EXECUTING') return { label: '付款中', tag: 'info' }
  if (row.executionStatus === 'EXECUTE_FAILED') return { label: '自动付款失败', tag: 'danger' }
  return { label: '待付款', tag: 'warning' }
}

/** 未付出且没有正在执行的付款时，才允许登记线下付款。 */
export function canConfirmPayout(row: RefundApprovalVO): boolean {
  return row.status === 'APPROVED' && ['NOT_APPLICABLE', 'EXECUTE_FAILED'].includes(row.executionStatus)
}

/** 款已付出但售后工单没更新：客户此时查到的仍是旧进度。 */
export function awaitsOrderSync(row: RefundApprovalVO): boolean {
  return row.executionStatus === 'EXECUTED' && row.writeBackStatus === 'PENDING'
}

export function formatAfterSalesTime(ms: number): string {
  return ms > 0 ? new Date(ms).toLocaleString('zh-CN', { hour12: false }) : '-'
}
