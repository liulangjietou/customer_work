import type { Page } from '@playwright/test'
import { expect, test } from './fixtures/adminTestFixture'
import { deskFixture } from './fixtures/serviceDeskFixture'

const ok = (data: unknown) => ({ code: 0, data })
const tenants = [
  { id: 801, tenantCode: 'acceptance', tenantName: '验收租户', status: 'ACTIVE', reserved: false, createTime: '2026-09-15 10:00:00' },
  { id: 1, tenantCode: 'default', tenantName: '默认租户', status: 'ACTIVE', reserved: true, createTime: '2026-09-15 10:00:00' },
]
const delivery = {
  operation: 'SESSION_REVOKE', status: 'FAILED', sessionRevocationStatus: 'EPOCH_ENFORCED', channelDisableStatus: 'NOT_REQUIRED',
  channelsDisabledCount: 0, attempts: 3, lastError: 'nacos unavailable', createdAtMs: 1789070400000, publishedAtMs: null,
}
async function openTenants(page: Page) {
  await page.route('**/api/auth/permissions', (r) => r.fulfill({ json: ok(['tenant:view', 'tenant:edit']) }))
  await page.route('**/api/tenant/page?*', (r) => r.fulfill({ json: ok({ total: 2, list: tenants }) }))
  await page.goto('/system/tenant')
}
const row = (page: Page, name: string) => page.getByRole('row').filter({ hasText: name })
async function noOverflow(page: Page) {
  expect(await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)).toBeLessThanOrEqual(1)
}

test('强制下线确认后只发送一次，保留租户不可操作', async ({ page }) => {
  const writes: string[] = []
  await page.route('**/api/tenant/801/revoke-sessions', (r) => { writes.push(r.request().method()); return r.fulfill({ json: ok(null) }) })
  await openTenants(page)
  await expect(row(page, '默认租户').getByRole('button', { name: '强制下线' })).toBeDisabled()
  await row(page, '验收租户').getByRole('button', { name: '强制下线' }).click()
  await page.getByRole('dialog', { name: '强制下线确认' }).getByRole('button', { name: '确定' }).click()
  await expect(page.getByText('已强制下线', { exact: true })).toBeVisible()
  expect(writes).toEqual(['POST'])
})

for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }])
  test(`下发状态区分失败、无记录与读取失败 ${viewport.width}`, async ({ page }, testInfo) => {
    let reply: unknown = ok(delivery)
    await page.setViewportSize(viewport)
    await page.route('**/api/tenant/801/access-delivery', (r) => r.fulfill({ json: reply }))
    await openTenants(page)
    await row(page, '验收租户').getByRole('button', { name: '下发状态' }).click()
    const dialog = page.getByRole('dialog', { name: '下发状态 · 验收租户' })
    await expect(dialog.getByText('下发失败', { exact: true })).toBeVisible()
    await expect(dialog).toContainText('nacos unavailable（已尝试 3 次）')
    await noOverflow(page)
    await page.screenshot({ path: testInfo.outputPath(`tenant-delivery-${viewport.width}.png`) })
    reply = { code: 500, message: '读取失败' }
    await dialog.getByRole('button', { name: '刷新', exact: true }).click()
    await expect(dialog.getByText('数据更新失败，已保留上次结果')).toBeVisible()
    await expect(dialog.getByText('下发失败', { exact: true })).toBeVisible()
    reply = ok(null)
    await dialog.getByRole('button', { name: '刷新', exact: true }).click()
    await expect(dialog.getByText('这个租户还没有下发记录。')).toBeVisible()
  })

for (const viewport of [{ width: 1680, height: 1050 }, { width: 390, height: 844 }])
  test(`工单可查看智能体处理过程，未开启记录时如实说明 ${viewport.width}`, async ({ page }, testInfo) => {
    const requests: string[] = []
    let view = { ticketId: 'TK-1', dialogStage: 'PROCESSING', recorded: true, complete: false,
      steps: [{ type: 'final-answer', tool: null, createdAtMs: 1789070401000 }, { type: 'tool-call', tool: 'queryOrder', createdAtMs: 1789070400000 }] }
    await page.setViewportSize(viewport)
    await deskFixture(page)
    await page.route('**/api/ticket/TK-*/execution', (r) => { requests.push(r.request().url()); return r.fulfill({ json: ok(view) }) })
    await page.goto('/ticket/user-ticket')
    await page.getByRole('button', { name: '查看', exact: true }).first().click()
    if (viewport.width < 700) await page.getByRole('button', { name: '工单信息', exact: true }).click()
    const panel = page.getByRole('region', { name: '智能体处理过程' })
    await expect(panel).toBeVisible()
    expect(requests).toEqual([])
    await panel.getByRole('button', { name: '查看过程', exact: true }).click()
    await expect(panel).toContainText('当前阶段：业务处理')
    await expect(panel).toContainText('调用工具：queryOrder')
    await expect(panel).toContainText('部分信息读取失败')
    await panel.scrollIntoViewIfNeeded()
    await noOverflow(page)
    await page.screenshot({ path: testInfo.outputPath(`ticket-execution-${viewport.width}.png`) })
    view = { ...view, complete: true, recorded: false, steps: [] }
    await panel.getByRole('button', { name: '刷新过程', exact: true }).click()
    await expect(panel).toContainText('系统没有开启处理过程记录')
  })
