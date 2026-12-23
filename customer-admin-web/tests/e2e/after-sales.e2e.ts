import type { Page } from '@playwright/test'
import { expect, test } from './fixtures/adminTestFixture'

const ALL = ['after-sales:view', 'after-sales:handle', 'after-sales:approve']
const approval = {
  id: 'AP-1', refundNo: 'RF-1', sessionId: 's-1', orderId: 'order-A', amount: '299.00', reason: '商品有划痕',
  status: 'PENDING', operator: null, decisionNote: null, createdAtMs: 1789086000000, decidedAtMs: 0,
  executionStatus: 'NOT_APPLICABLE', executionFailureReason: null, executionAttempts: 0,
  writeBackStatus: 'NONE',
}
const returned = {
  refundNo: 'RT-1', orderId: 'order-B', type: 'RETURN', status: 'PENDING', amount: null, reason: '尺寸不合适',
  newSpec: null, operator: null, handleNote: null, createdAtMs: 1789086000000, handledAtMs: 0, approvalId: null,
}
const invoice = {
  id: 7, orderId: 'order-C', invoiceTitle: '示例公司', status: 'PENDING', invoiceNo: null, operator: null,
  handleNote: null, createdAtMs: 1789086000000, handledAtMs: 0,
}
const ok = (data: unknown) => ({ code: 0, data })

async function fixture(page: Page, permissions = ALL) {
  const state = {
    summary: { approvals: 1, requests: 1, invoices: 1 },
    approvals: [approval] as (typeof approval)[],
    requests: [returned, { ...returned, refundNo: 'RF-1', type: 'REFUND', approvalId: 'AP-1' }] as unknown[],
    invoices: [invoice] as unknown[],
    writes: [] as { path: string; body: unknown }[],
  }
  await page.route('**/api/auth/permissions', (route) => route.fulfill({ json: ok(permissions) }))
  await page.route('**/api/ticket/after-sales/**', (route) => {
    const request = route.request()
    const path = new URL(request.url()).pathname.split('/after-sales')[1]
    if (request.method() === 'POST') {
      state.writes.push({ path, body: request.postDataJSON() })
      return route.fulfill({ json: ok({}) })
    }
    if (path === '/summary') return route.fulfill({ json: ok(state.summary) })
    const items = path === '/approvals' ? state.approvals : path === '/requests' ? state.requests : state.invoices
    return route.fulfill({ json: ok({ total: items.length, items }) })
  })
  return state
}

const dialog = (page: Page) => page.getByRole('dialog')
const row = (page: Page, text: string) => page.locator('.el-table__body tr:visible').filter({ hasText: text })

test('拒绝退款必须填写原因，提交到所选审批单', async ({ page }) => {
  const state = await fixture(page)
  await page.goto('/ticket/after-sales')
  await row(page, 'order-A').getByRole('button', { name: '拒绝' }).click()
  await expect(dialog(page)).toContainText('订单 order-A · 退款金额 299.00')
  await dialog(page).getByRole('button', { name: '确认拒绝' }).click()
  await expect(dialog(page)).toContainText('请填写拒绝原因')
  expect(state.writes).toEqual([])

  await dialog(page).getByRole('textbox').fill('已超过退款期限')
  await dialog(page).getByRole('button', { name: '确认拒绝' }).click()
  await expect(dialog(page)).not.toBeVisible()
  expect(state.writes).toEqual([{ path: '/approvals/AP-1/deny', body: { note: '已超过退款期限' } }])
})

test('审批通过但未付款时显示待付款并可登记，已付款的不能重复登记', async ({ page }) => {
  const state = await fixture(page)
  state.approvals = [
    { ...approval, status: 'APPROVED' },
    { ...approval, id: 'AP-2', orderId: 'order-paid', status: 'APPROVED', executionStatus: 'EXECUTED' },
  ]
  await page.goto('/ticket/after-sales')
  await expect(row(page, 'order-A')).toContainText('待付款')
  await expect(row(page, 'order-paid')).toContainText('已付款')
  await expect(row(page, 'order-paid').getByRole('button')).toHaveCount(0)
  await row(page, 'order-A').getByRole('button', { name: '登记已付款' }).click()
  await dialog(page).getByRole('button', { name: '确认已付款' }).click()
  await expect(dialog(page)).not.toBeVisible()
  expect(state.writes.map((item) => item.path)).toEqual(['/approvals/AP-1/confirm-execution'])
})

test('已付款但售后工单没更新时单独提示，重新同步不会再次登记付款', async ({ page }) => {
  const state = await fixture(page)
  state.approvals = [{ ...approval, status: 'APPROVED', executionStatus: 'EXECUTED', writeBackStatus: 'PENDING' }]
  await page.goto('/ticket/after-sales')
  await expect(row(page, 'order-A')).toContainText('工单待更新')
  await expect(row(page, 'order-A').getByRole('button', { name: '登记已付款' })).toHaveCount(0)
  await row(page, 'order-A').getByRole('button', { name: '更新工单' }).click()
  await dialog(page).getByRole('button', { name: '重新更新' }).click()
  await expect(dialog(page)).not.toBeVisible()
  expect(state.writes.map((item) => item.path)).toEqual(['/approvals/AP-1/sync'])
})

test('带审批单的退款不能在售后申请里绕过审批，发票登记必须有号码', async ({ page }) => {
  const state = await fixture(page)
  await page.goto('/ticket/after-sales')
  await page.getByRole('tab', { name: /售后申请/ }).click()
  await expect(row(page, 'RF-1')).toContainText('在退款审批中处理')
  await expect(row(page, 'RF-1').getByRole('button')).toHaveCount(0)
  await row(page, 'RT-1').getByRole('button', { name: '通过' }).click()
  await dialog(page).getByRole('button', { name: '确认通过' }).click()
  await expect(dialog(page)).not.toBeVisible()

  await page.getByRole('tab', { name: /发票申请/ }).click()
  await row(page, 'order-C').getByRole('button', { name: '登记开票' }).click()
  await dialog(page).getByRole('button', { name: '确认已开票' }).click()
  await expect(dialog(page)).toContainText('请填写发票号码')
  await dialog(page).getByLabel('发票号码').fill('INV-2026-1')
  await dialog(page).getByRole('button', { name: '确认已开票' }).click()
  await expect(dialog(page)).not.toBeVisible()
  expect(state.writes).toEqual([
    { path: '/requests/RT-1/approve', body: { note: '' } },
    { path: '/invoices/7/issue', body: { invoiceNo: 'INV-2026-1', note: '' } },
  ])
})

test('只有处理权限时退款审批仅可查看', async ({ page }) => {
  await fixture(page, ['after-sales:view', 'after-sales:handle'])
  await page.goto('/ticket/after-sales')
  await expect(row(page, 'order-A')).toContainText('仅可查看')
  await expect(row(page, 'order-A').getByRole('button')).toHaveCount(0)
})

test('提交失败保留弹窗与已填原因', async ({ page }) => {
  await fixture(page)
  await page.route('**/api/ticket/after-sales/approvals/AP-1/deny', (route) => route.fulfill({
    json: { code: 40057, message: '售后单状态已变化或须在退款审批中处理，请刷新后重试' },
  }))
  await page.goto('/ticket/after-sales')
  await row(page, 'order-A').getByRole('button', { name: '拒绝' }).click()
  await dialog(page).getByRole('textbox').fill('核对后拒绝')
  await dialog(page).getByRole('button', { name: '确认拒绝' }).click()
  await expect(dialog(page).getByRole('alert')).toContainText('售后单状态已变化')
  await expect(dialog(page).getByRole('textbox')).toHaveValue('核对后拒绝')
})

test('定时读取发现新待办后更新数量与列表', async ({ page }) => {
  await page.clock.install()
  const state = await fixture(page)
  await page.goto('/ticket/after-sales')
  await expect(row(page, 'order-A')).toBeVisible()
  state.summary = { ...state.summary, approvals: 2 }
  state.approvals = [{ ...approval, id: 'AP-9', orderId: 'order-new' }, approval]
  await page.clock.runFor(30_000)
  await expect(page.getByRole('tab', { name: /退款审批/ })).toContainText('2')
  await expect(row(page, 'order-new')).toBeVisible()
})

for (const width of [1440, 390]) {
  test(`${width} 宽度下页面不横向溢出`, async ({ page }, testInfo) => {
    await fixture(page)
    await page.setViewportSize({ width, height: 900 })
    await page.goto('/ticket/after-sales')
    await expect(row(page, 'order-A')).toBeVisible()
    await page.screenshot({ path: testInfo.outputPath(`after-sales-${width}.png`), animations: 'disabled' })
    expect(await page.evaluate(() => document.documentElement.scrollWidth - innerWidth)).toBeLessThanOrEqual(0)
  })
}
