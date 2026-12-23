import { expect, test } from './fixtures/adminTestFixture'
import type { Page } from '@playwright/test'

const version = (id: number, versionNo: number) => ({
  id,
  versionNo,
  checkpoint: `policy-${id}`,
  snapshotHash: 'snapshot-hash',
  documentCount: 2,
  qualityScore: 1,
  qualityStatus: 'PASSED',
  changeNote: `来源版本 ${id}`,
  createTime: '',
})
type Projection = {
  versionId: number
  status: 'READY' | 'BLOCKED'
  serving: boolean
  chunkCount: number
  syncedAtMs: number
}
const projection = (
  versionId: number,
  status: Projection['status'],
  serving: boolean,
): Projection => ({ versionId, status, serving, chunkCount: 5, syncedAtMs: 1 })

async function openVersions(
  page: Page,
  projections: () => object,
  permissions = ['knowledge-base:view', 'knowledge-base:edit'],
) {
  const json = (pattern: string, body: () => object) =>
    page.route(pattern, (route) => route.fulfill({ json: body() }))
  await json('**/api/auth/permissions', () => ({ code: 0, data: permissions }))
  await json('**/api/aiconfig/knowledge-base/page?*', () => ({
    code: 0,
    data: {
      total: 1,
      list: [
        {
          id: 7,
          kbName: '售后服务知识库',
          baseUrl: 'https://knowledge.example.invalid',
          appId: 'fixture',
          apiKeyMasked: '****',
          contentType: 'application/json',
          extraHeaders: null,
          topN: 5,
          scoreThreshold: 0.15,
          status: 1,
          testStatus: 1,
          testTime: '',
          remark: '',
          currentVersionId: 72,
          latestVersionNo: 5,
          createTime: '',
          updateTime: '',
        },
      ],
    },
  }))
  await json('**/api/aiconfig/knowledge-base/7/sources', () => ({ code: 0, data: [] }))
  await json('**/api/aiconfig/knowledge-base/7/versions', () => ({
    code: 0,
    data: [version(72, 5), version(71, 4), version(70, 3)],
  }))
  await json('**/api/aiconfig/knowledge-base/7/projections', projections)
  await json('**/api/aiconfig/knowledge-base/7/versions/*/publish-check', () => ({
    code: 0,
    data: { publicChunkCount: 5, scanLimit: 50000, level: 'NORMAL' },
  }))
  await page.goto('/aiconfig/knowledge-base')
  await page.getByRole('button', { name: '管理知识源' }).click()
  await page.getByRole('tab', { name: '版本记录', exact: true }).click()
}
const row = (page: Page, versionNo: number) =>
  page.getByRole('row').filter({ has: page.getByRole('cell', { name: `v${versionNo}`, exact: true }) })

test('发布新版本后，列表改为显示该版本在用', async ({ page }, testInfo) => {
  let rows = [projection(71, 'READY', true), projection(70, 'BLOCKED', false)]
  let published = 0
  await openVersions(page, () => ({ code: 0, data: rows }))
  await page.route('**/api/aiconfig/knowledge-base/7/versions/72/project', (route) => {
    published += 1
    rows = [
      projection(72, 'READY', true),
      projection(71, 'READY', false),
      projection(70, 'BLOCKED', false),
    ]
    return route.fulfill({
      json: { code: 0, data: { chunkCount: 5, publicChunkCount: 5, skippedChunkCount: 0 } },
    })
  })
  await expect(row(page, 5)).toContainText('未发布')
  await expect(row(page, 5).getByText('未发布', { exact: true })).toBeInViewport()
  await expect(row(page, 4)).toContainText('客服在用')
  await expect(row(page, 3)).toContainText('需重新发布')

  await row(page, 5).getByRole('button', { name: '发布', exact: true }).click()
  const confirm = page.getByRole('dialog', { name: '发布 v5 到客服端' })
  await expect(confirm).toContainText('其他版本不再参与检索')
  await expect(confirm).toContainText('客户可检索 5 个分片，单次检索最多扫描 50000 个')
  await confirm.getByRole('button', { name: '取消' }).click()
  expect(published).toBe(0)

  await row(page, 5).getByRole('button', { name: '发布', exact: true }).click()
  await confirm.getByRole('button', { name: '发布', exact: true }).click()
  await expect(page.getByText('v5 已发布，客户可检索 5 个分片')).toBeVisible()
  await expect(row(page, 5)).toContainText('客服在用')
  await expect(row(page, 4)).toContainText('已被替换')
  expect(published).toBe(1)
  await expect(row(page, 5).getByText('客服在用', { exact: true })).toBeInViewport()
  await page.screenshot({ path: testInfo.outputPath('knowledge-publish.png'), animations: 'disabled' })
  await page.setViewportSize({ width: 390, height: 844 })
  const republish = row(page, 5).getByRole('button', { name: '重新发布' })
  await republish.scrollIntoViewIfNeeded()
  await expect(republish).toBeInViewport()
  await page.screenshot({ path: testInfo.outputPath('knowledge-publish-mobile.png'), animations: 'disabled' })
})

test('没有客户可见内容时给出提醒，不当作正常发布', async ({ page }) => {
  await openVersions(page, () => ({ code: 0, data: [] }))
  await page.route('**/api/aiconfig/knowledge-base/7/versions/72/project', (route) =>
    route.fulfill({
      json: { code: 0, data: { chunkCount: 5, publicChunkCount: 0, skippedChunkCount: 0 } },
    }),
  )
  await row(page, 5).getByRole('button', { name: '发布', exact: true }).click()
  await page
    .getByRole('dialog', { name: '发布 v5 到客服端' })
    .getByRole('button', { name: '发布', exact: true })
    .click()
  await expect(page.getByText(/没有客户可见的内容/)).toBeVisible()
})

test('发布前提示分片量超限，读取失败时不当作正常', async ({ page }) => {
  await openVersions(page, () => ({ code: 0, data: [] }))
  let response: object = {
    code: 0,
    data: { publicChunkCount: 50001, scanLimit: 50000, level: 'OVER_LIMIT' },
  }
  await page.route('**/api/aiconfig/knowledge-base/7/versions/72/publish-check', (route) =>
    route.fulfill({ json: response }),
  )
  const confirm = page.getByRole('dialog', { name: '发布 v5 到客服端' })
  await row(page, 5).getByRole('button', { name: '发布', exact: true }).click()
  await expect(confirm).toContainText('已超出上限，靠后的内容客户检索不到')
  await confirm.getByRole('button', { name: '取消' }).click()

  response = { code: 50000, message: '读取失败' }
  await row(page, 5).getByRole('button', { name: '发布', exact: true }).click()
  await expect(confirm).toContainText('未能读取分片量')
})

test('发布状态读取失败时说明原因并可重试，不显示成未发布', async ({ page }) => {
  let attempts = 0
  await openVersions(page, () =>
    ++attempts === 1
      ? { code: 50000, message: '客服端库不可达' }
      : { code: 0, data: [projection(72, 'READY', true)] },
  )
  await expect(page.getByText('客服端发布状态读取失败')).toBeVisible()
  await expect(row(page, 5)).not.toContainText('未发布')
  await page.getByRole('button', { name: '重新读取' }).click()
  await expect(row(page, 5)).toContainText('客服在用')
})

test('只有查看权限的账号看得到状态，没有发布按钮', async ({ page }) => {
  await openVersions(
    page,
    () => ({ code: 0, data: [projection(72, 'READY', true)] }),
    ['knowledge-base:view'],
  )
  await expect(row(page, 5)).toContainText('客服在用')
  await expect(page.getByRole('button', { name: /发布$/ })).toHaveCount(0)
})
