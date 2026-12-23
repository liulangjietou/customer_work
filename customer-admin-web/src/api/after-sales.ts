import { request } from './request'
import type {
  AfterSalesPage,
  AfterSalesPageQuery,
  AfterSalesRequestVO,
  AfterSalesSummary,
  InvoiceRequestVO,
  RefundApprovalVO,
} from '@/types/after-sales'

const BASE_URL = '/ticket/after-sales'

function post<T>(path: string, data?: unknown) {
  return request<T>({ url: `${BASE_URL}${path}`, method: 'post', data })
}

function page<T>(path: string, params: AfterSalesPageQuery) {
  return request<AfterSalesPage<T>>({ url: `${BASE_URL}${path}`, method: 'get', params })
}

const id = encodeURIComponent

export function getAfterSalesSummary() {
  return request<AfterSalesSummary>({ url: `${BASE_URL}/summary`, method: 'get' })
}

export const pageRefundApprovals = (query: AfterSalesPageQuery) => page<RefundApprovalVO>('/approvals', query)
export const approveRefund = (approvalId: string, note?: string) =>
  post<RefundApprovalVO>(`/approvals/${id(approvalId)}/approve`, { note })
export const denyRefund = (approvalId: string, note: string) =>
  post<RefundApprovalVO>(`/approvals/${id(approvalId)}/deny`, { note })
export const confirmRefundPaid = (approvalId: string) =>
  post<RefundApprovalVO>(`/approvals/${id(approvalId)}/confirm-execution`)
export const syncRefundOrder = (approvalId: string) =>
  post<RefundApprovalVO>(`/approvals/${id(approvalId)}/sync`)

export const pageAfterSalesRequests = (query: AfterSalesPageQuery) => page<AfterSalesRequestVO>('/requests', query)
export const approveAfterSalesRequest = (refundNo: string, note?: string) =>
  post<AfterSalesRequestVO>(`/requests/${id(refundNo)}/approve`, { note })
export const denyAfterSalesRequest = (refundNo: string, note: string) =>
  post<AfterSalesRequestVO>(`/requests/${id(refundNo)}/deny`, { note })
export const completeAfterSalesRequest = (refundNo: string, note?: string) =>
  post<AfterSalesRequestVO>(`/requests/${id(refundNo)}/complete`, { note })

export const pageInvoiceRequests = (query: AfterSalesPageQuery) => page<InvoiceRequestVO>('/invoices', query)
export const issueInvoice = (invoiceId: number, invoiceNo: string, note?: string) =>
  post<InvoiceRequestVO>(`/invoices/${invoiceId}/issue`, { invoiceNo, note })
export const rejectInvoice = (invoiceId: number, note: string) =>
  post<InvoiceRequestVO>(`/invoices/${invoiceId}/reject`, { note })
