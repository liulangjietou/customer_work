// 退租归档、交付确认、申请擦除与回执的页面流程。
import type { Page } from '@playwright/test'
import { expect, test } from './fixtures/adminTestFixture'

const ok = (data: unknown) => ({ code: 0, data })
const sha256 = 'a'.repeat(64)
const permissions = ['tenant:view', 'tenant:edit', 'tenant:offboard', 'tenant:archive-download']
const tenants = [
  { id: 901, tenantCode: 'gone', tenantName: '退租客户', status: 'TERMINATED', reserved: false, createTime: '2026-09-15 10:00:00' },
  { id: 902, tenantCode: 'alive', tenantName: '在租客户', status: 'ACTIVE', reserved: false, createTime: '2026-09-15 10:00:00' },
]
const archived = {
  taskId: 't1', tenantId: 'gone', status: 'ARCHIVED', requestedByName: 'maker', createdAtMs: 1789070400000,
  archiveBytes: 2048, archiveSha256: sha256, archivedAtMs: 1789070500000, archiveExpiresAtMs: 1791662500000, archiveAvailable: true,
  downloadCount: 0, lastDownloadedAtMs: null, deliveredAtMs: null as number | null, deliveredByName: null as string | null,
  governedRequestId: null, eraseStartedAtMs: null, erasedAtMs: null as number | null, receiptJson: null as string | null,
  receiptSha256: null as string | null, attempts: 0, lastError: null as string | null, eraseBlockers: ['尚未确认客户完整收到归档包'],
  items: [{ storeName: 'admin-db', itemName: 'ai_agent', disposition: 'ERASE', archivedCount: 3, archivedBytes: 900, archivedSha256: sha256, residualCount: null as number | null, note: null }],
}

async function openOffboarding(page: Page, state: () => unknown, granted = permissions) {
  await page.route('**/api/auth/permissions', r => r.fulfill({ json: ok(granted) }))
  await page.route('**/api/tenant/page?*', r => r.fulfill({ json: ok({ total: 2, list: tenants }) }))
  await page.route('**/api/tenant/901/offboarding', r => r.fulfill({ json: ok(state()) }))
  await page.goto('/system/tenant')
  await page.getByRole('row').filter({ hasText: '退租客户' }).getByRole('button', { name: '归档与擦除' }).click()
  return page.getByRole('dialog', { name: '归档与擦除 · 退租客户' })
}

for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }])
  test(`归档、下载、确认交付、申请擦除到回执的完整流程 ${viewport.width}`, async ({ page }, testInfo) => {
    let state: typeof archived | null = null
    const writes: Array<{ path: string; body: unknown }> = []
    await page.setViewportSize(viewport)
    await page.route('**/api/tenant/901/offboarding/**', async r => {
      const path = new URL(r.request().url()).pathname.split('/offboarding/')[1]
      if (path === 'archive/download') {
        state = { ...state!, downloadCount: 1, lastDownloadedAtMs: 1789070600000 }
        return r.fulfill({ status: 200, contentType: 'application/octet-stream',
          headers: { 'Content-Disposition': 'attachment; filename="gone-archive.zip"' }, body: 'zip' })
      }
      writes.push({ path, body: r.request().postDataJSON() })
      if (path === 'archive') state = archived
      if (path === 'delivery') state = { ...state!, deliveredAtMs: 1789070700000, deliveredByName: 'maker', eraseBlockers: [] }
      if (path === 'erase') state = { ...state!, eraseBlockers: ['擦除申请已提交，等待另一名管理员复核'] }
      return r.fulfill({ json: ok(state) })
    })
    const dialog = await openOffboarding(page, () => state)
    await expect(page.getByRole('row').filter({ hasText: '在租客户' }).getByRole('button', { name: '归档与擦除' })).toHaveCount(0)
    await expect(page.getByRole('row').filter({ hasText: '退租客户' }).getByRole('button', { name: '恢复' })).toBeDisabled()

    await dialog.getByRole('button', { name: '开始归档' }).click()
    await expect(dialog.getByText('已归档', { exact: true })).toBeVisible()
    await expect(dialog.getByRole('button', { name: '申请擦除' })).toBeDisabled()
    await page.screenshot({ path: testInfo.outputPath(`offboarding-archived-${viewport.width}.png`) })

    const downloaded = page.waitForEvent('download')
    await dialog.getByRole('button', { name: '下载归档' }).click()
    expect((await downloaded).suggestedFilename()).toBe('gone-archive.zip')
    await expect(dialog).toContainText('1 次')

    await dialog.getByRole('textbox', { name: '客户报回的 SHA-256' }).fill(` ${sha256} `)
    await dialog.getByRole('button', { name: '核对并确认交付' }).click()
    await expect(dialog.getByRole('button', { name: '申请擦除' })).toBeEnabled()
    await dialog.getByRole('button', { name: '申请擦除' }).click()
    const confirm = page.getByRole('dialog', { name: '申请擦除', exact: true })
    await expect(confirm).toContainText('不能恢复')
    await confirm.getByRole('button', { name: '提交复核' }).click()
    await expect(confirm.getByText('请填写 500 字以内的擦除依据')).toBeVisible()
    await confirm.getByRole('textbox').fill('客户确认函 2026-001')
    await confirm.getByRole('button', { name: '提交复核' }).click()
    await expect(dialog).toContainText('等待另一名管理员复核')
    await expect(dialog.getByRole('button', { name: '申请擦除' })).toBeDisabled()
    expect(writes).toEqual([
      { path: 'archive', body: null }, { path: 'delivery', body: { sha256 } }, { path: 'erase', body: { reason: '客户确认函 2026-001' } },
    ])

    state = { ...state!, status: 'ERASED', archiveAvailable: false, eraseBlockers: [], erasedAtMs: 1789071000000,
      receiptJson: '{"tenantId":"gone"}', receiptSha256: 'b'.repeat(64), items: [{ ...archived.items[0], residualCount: 0 }] }
    await dialog.getByRole('button', { name: '刷新', exact: true }).click()
    await expect(dialog.getByText('已擦除', { exact: true })).toBeVisible()
    await expect(dialog.getByRole('button', { name: '下载归档' })).toHaveCount(0)
    await expect(dialog.getByRole('button', { name: '重新归档' })).toHaveCount(0)
    const receipt = page.waitForEvent('download')
    await dialog.getByRole('button', { name: '下载回执' }).click()
    expect((await receipt).suggestedFilename()).toBe('gone-erase-receipt.json')
    expect(await page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth)).toBeLessThanOrEqual(1)
    await page.screenshot({ path: testInfo.outputPath(`offboarding-erased-${viewport.width}.png`) })
  })

test('只有查看权限时不出现归档、下载和擦除操作', async ({ page }) => {
  const dialog = await openOffboarding(page, () => archived, ['tenant:view'])
  await expect(dialog.getByText('已归档', { exact: true })).toBeVisible()
  for (const name of ['下载归档', '核对并确认交付', '重新归档', '申请擦除'])
    await expect(dialog.getByRole('button', { name })).toHaveCount(0)
})

test('擦除失败显示原因并可重试，但不能重新归档', async ({ page }) => {
  let state = { ...archived, status: 'ERASE_FAILED', archiveAvailable: true, eraseBlockers: [] as string[], lastError: 'minio unavailable' as string | null }
  let retries = 0
  await page.route('**/api/tenant/901/offboarding/retry', r => {
    retries += 1; state = { ...state, status: 'ERASING', lastError: null }
    return r.fulfill({ json: ok(state) })
  })
  const dialog = await openOffboarding(page, () => state)
  await expect(dialog).toContainText('minio unavailable')
  await expect(dialog.getByRole('button', { name: '重新归档' })).toHaveCount(0)
  await dialog.getByRole('button', { name: '重试', exact: true }).click()
  await expect(dialog.getByText('擦除中', { exact: true })).toBeVisible()
  expect(retries).toBe(1)
})
