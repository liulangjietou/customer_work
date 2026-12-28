import type { Page } from '@playwright/test'
import { expect, test } from './fixtures/adminTestFixture'

const ok = (data: unknown) => ({ json: { code: 0, data } })
const host = {
  id: 3,
  name: '大文件测试',
  groupName: '归档',
  host: 'sftp.example.test',
  port: 22,
  username: 'fixture',
  authType: 'PASSWORD',
  fingerprint: 'SHA256:fixture',
  rootPath: '.',
  dateMode: 'MODIFIED',
  dateTemplate: '/daily/{yyyyMMdd}/',
  connectTimeoutMs: 10000,
  readTimeoutMs: 30000,
  owner: true,
  permissions: ['MANAGE'],
  grants: [],
}
const size = 782 * 1024 * 1024
const report = {
  name: 'report.dat',
  path: '/report.dat',
  size,
  directory: false,
  modifiedAt: 1798560000000,
  permissions: '644',
  uid: 3,
  gid: 1,
}
const first = {
  kind: 'text',
  size,
  charset: 'GB18030',
  text: '名称|金额\r\n张三|00.20',
  revision: 'v1',
  editable: true,
  offset: 0,
  more: true,
  nextOffset: 262140,
  modifiedAt: report.modifiedAt,
}
const last = { ...first, text: '王五|123.40', revision: 'v2', offset: size - 12, more: false, nextOffset: size }

async function setup(page: Page) {
  await page.route('**/api/sftp/connections', (route) => route.fulfill(ok([host])))
  await page.route('**/api/sftp/list?*', (route) => {
    const path = new URL(route.request().url()).searchParams.get('path')
    const entries =
      path === '/' ? [report, { ...report, name: 'archives', path: '/archives', directory: true, size: 0 }] : []
    return route.fulfill(ok({ entries, total: entries.length }))
  })
  await page.goto('/tools/sftp')
  await expect(page.getByText('report.dat', { exact: true })).toBeVisible()
}

test('分段查看与编辑只提交当前范围，冲突不丢弃草稿，保存回读后可回首段', async ({ page }) => {
  const seeks: URL[] = []
  await page.route('**/api/sftp/preview?*', (route) => {
    const url = new URL(route.request().url())
    seeks.push(url)
    return route.fulfill(ok(url.searchParams.has('seek') ? last : first))
  })
  const saves: unknown[] = []
  await page.route('**/api/sftp/save', (route) => {
    saves.push(route.request().postDataJSON())
    return route.fulfill(
      saves.length === 1
        ? { json: { code: 40000, message: '远程文件已修改' } }
        : ok({ ...last, text: '已回读', revision: 'v3' }),
    )
  })
  await setup(page)
  await page.getByText('report.dat', { exact: true }).click()
  await expect(page.getByText('张三', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '末段' }).click()
  await expect(page.getByText('王五', { exact: true })).toBeVisible()
  expect(seeks.at(-1)?.searchParams.get('seek')).toBe('true')
  expect(seeks.at(-1)?.searchParams.get('offset')).toBe(String(size))
  await page.getByRole('button', { name: '编辑本段' }).click()
  await page.locator('.monaco-editor .view-lines').first().click()
  // Monaco 根据浏览器 UA 选择快捷键，测试机的系统可能与模拟的 Chrome 不同。
  const selectAll = await page.evaluate(() => (navigator.userAgent.includes('Macintosh') ? 'Meta+a' : 'Control+a'))
  await page.keyboard.press(selectAll)
  await page.keyboard.type('entry|1.23')
  for (let i = 0; i < 2; i++) {
    await page.getByRole('button', { name: '保存并生成版本' }).click()
    await expect(page.getByText(/仅替换当前显示的内容/)).toBeVisible()
    await page.getByRole('button', { name: '确认', exact: true }).click()
    if (!i) {
      await expect(page.getByText('远程文件已修改')).toBeVisible()
      await expect(page.locator('.monaco-editor')).toContainText('entry|1.23')
    }
  }
  await expect(page.locator('.monaco-editor')).toContainText('已回读')
  expect(saves[0]).toEqual({
    connectionId: 3,
    path: report.path,
    text: 'entry|1.23',
    charset: 'GB18030',
    remark: '',
    revision: 'v2',
    offset: last.offset,
    nextOffset: last.nextOffset,
    expectedSize: size,
    expectedModifiedAt: report.modifiedAt,
  })
  expect(saves[1]).toEqual(saves[0])
  await page.getByRole('button', { name: '首段' }).click()
  await expect(page.locator('.monaco-editor')).toContainText('张三')
})

test('上传同名文件选择跳过，队列展示真实结果', async ({ page }) => {
  await setup(page)
  let body = ''
  await page.route('**/api/sftp/upload', (route) => {
    body = route.request().postDataBuffer()?.toString('utf8') || ''
    return route.fulfill(ok({ offset: 3, path: null, done: true }))
  })
  await page
    .locator('.files input[type=file]')
    .first()
    .setInputFiles({ name: 'report.dat', mimeType: 'text/plain', buffer: Buffer.from('123') })
  await page.getByText('跳过', { exact: true }).click()
  await page.getByRole('button', { name: '开始传输' }).click()
  await expect(page.locator('.queue')).toContainText('已跳过')
  expect(body).toContain('skip')
  expect(body).toContain('/report.dat')
})

test('从目录树跳转后当前窗口只展示新目录', async ({ page }) => {
  await setup(page)
  await page.getByRole('button', { name: '浏览目录' }).click()
  await page.getByRole('tree').getByText('archives').click()
  await expect(page.getByText('当前目录或筛选结果为空')).toBeVisible()
  await expect(page.getByRole('button', { name: 'archives' })).toBeVisible()
})

test('历史版本支持差异查看和恢复，未确认发布状态有标记', async ({ page }) => {
  await setup(page)
  const small = { ...first, size: 10, text: '001,12', more: false, nextOffset: 10 }
  await page.route('**/api/sftp/preview?*', (route) => {
    const id = new URL(route.request().url()).searchParams.get('versionId')
    return route.fulfill(ok({ ...small, text: id === '1' ? '001,11' : small.text }))
  })
  await page.route('**/api/sftp/versions?*', (route) =>
    route.fulfill(
      ok(
        [2, 1].map((id) => ({
          id,
          versionNo: id,
          username: 'fixture',
          sizeBytes: 10,
          remark: '保存' + id,
          createdAt: '2026-12-26T15:00:00',
          publishStatus: id === 2 ? 'UNCERTAIN' : 'SAVED',
        })),
      ),
    ),
  )
  let restored: unknown
  await page.route('**/api/sftp/restore', (route) => {
    restored = route.request().postDataJSON()
    return route.fulfill(ok({ ...small, text: '001,11' }))
  })
  await page.getByText('report.dat', { exact: true }).click()
  await page.getByRole('button', { name: '历史版本' }).click()
  await expect(page.getByText('待核对')).toBeVisible()
  await page.getByRole('dialog').locator('thead .el-checkbox').click()
  await page.getByRole('button', { name: '对比选中的两个版本' }).click()
  await expect(page.locator('.monaco-diff-editor')).toContainText('001,11')
  await expect(page.locator('.monaco-diff-editor')).toContainText('001,12')
  await page.getByRole('button', { name: '返回版本列表' }).click()
  await page.getByRole('row').filter({ hasText: '保存1' }).getByRole('button', { name: '恢复' }).click()
  await page.getByRole('button', { name: '确认', exact: true }).click()
  await expect(page.getByText('已保存并重新读取远端文件')).toBeVisible()
  expect(restored).toEqual({ connectionId: 3, path: report.path, versionId: 1, remark: '' })
})

test('单向同步仅补全源端新增内容，先建父目录，保留目标独有及较新的文件', async ({ page }) => {
  const actions: unknown[] = []
  await setup(page)
  const contents: Record<string, (typeof report)[]> = {
    '/archives': [
      { ...report, name: 'keep.txt', path: '/archives/keep.txt' },
      { ...report, path: '/archives/report.dat', modifiedAt: report.modifiedAt + 1000 },
    ],
    '/daily': [
      { ...report, name: 'data', path: '/daily/data', directory: true, size: 0 },
      { ...report, path: '/daily/report.dat' },
    ],
    '/daily/data': [{ ...report, name: 'new.csv', path: '/daily/data/new.csv' }],
  }
  await page.route('**/api/sftp/list?*', (route) => {
    const path = new URL(route.request().url()).searchParams.get('path')!
    if (path === '/') return route.fallback()
    const entries = contents[path] || []
    return route.fulfill(ok({ entries, total: entries.length }))
  })
  await page.route('**/api/sftp/action', (route) => {
    actions.push(route.request().postDataJSON())
    return route.fulfill(ok(null))
  })
  await page.route('**/api/sftp/transfer', (route) => {
    actions.push(route.request().postDataJSON())
    return route.fulfill(ok('/archives/data/new.csv'))
  })
  await page.getByRole('button', { name: '双窗口' }).click()
  await page.locator('.pane').first().locator('.file').filter({ hasText: 'archives' }).click()
  await expect(page.getByText('keep.txt', { exact: true })).toBeVisible()
  const right = page.locator('.pane').last()
  await right.getByRole('button', { name: '输入路径' }).click()
  await right.getByLabel('完整路径').fill('/daily/')
  await right.getByRole('button', { name: '前往' }).click()
  await expect(right.getByText('data', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: '对比同步' }).click()
  await page.getByRole('button', { name: '对比目录' }).click()
  await expect(page.getByText('仅目标端（保留）')).toBeVisible()
  await expect(page.getByText('目标更新')).toBeVisible()
  await page.getByRole('button', { name: '同步选中项' }).click()
  await expect(page.locator('.queue')).toContainText('2 完成')
  expect(actions).toEqual([
    { connectionId: 3, path: '/archives/data', action: 'mkdir' },
    {
      connectionId: 3,
      path: '/daily/data/new.csv',
      targetConnectionId: 3,
      target: '/archives/data/new.csv',
      move: false,
      conflict: 'skip',
    },
  ])
})

test('工具中心一级菜单映射到 SFTP 管理页，双窗口并排显示两个目录', async ({ page }, testInfo) => {
  const { buildAdminMenuTree } = await import('./fixtures/adminRoutes')
  const menu = buildAdminMenuTree()
  const workbench = menu.find((node) => node.permCode === 'workbench')!
  const sftp = workbench.children.find((node) => node.path === '/tools/sftp')!
  workbench.children = workbench.children.filter((node) => node !== sftp)
  menu.push({
    ...workbench,
    id: 2200,
    name: '工具中心',
    permCode: 'tools',
    icon: 'Tools',
    sort: 10,
    children: [{ ...sftp, permCode: 'sftp:view', icon: 'FolderOpened' }],
  })
  await page.setViewportSize({ width: 1600, height: 960 })
  await page.route('**/api/menu/routes', (route) => route.fulfill(ok(menu)))
  await page.route('**/api/auth/permissions', (route) => route.fulfill(ok(['sftp:view', 'sftp-admin:create'])))
  await page.route('**/api/sftp/connections', (route) =>
    route.fulfill(
      ok([
        { ...host, name: '对账主机', groupName: '业务', host: 'reports.example.test' },
        { ...host, name: '归档服务器', id: 4, host: 'archive.example.test' },
      ]),
    ),
  )
  await page.route('**/api/sftp/locations', (route) =>
    route.fulfill(
      ok({
        bookmarks: [
          { id: 10, connectionId: 3, path: '/reports' },
          { id: 11, connectionId: 4, path: '/backup' },
        ],
        recent: [{ id: 12, connectionId: 3, path: '/daily/20261228' }],
      }),
    ),
  )
  await page.route('**/api/sftp/list?*', (route) => {
    const source = new URL(route.request().url()).searchParams.get('connectionId') === '3'
    const names = source
      ? ['reports', 'daily', '20261228_还款清单.csv', 'report.dat', '月度汇总.xlsx', '交易核对结果.txt', 'error.log']
      : ['backup', 'data', '归档记录_20261227.csv', '20261227_还款清单.csv', '周报.xlsx']
    const entries = names.map((name, i) => ({
      ...report,
      name,
      path: '/' + name,
      directory: i < 2,
      size: i === 3 && source ? size : 13200 * i * i,
      modifiedAt: 1798435200000 - i * 3600000 - (source ? 0 : 86400000),
      permissions: i < 2 ? '755' : '644',
    }))
    return route.fulfill(ok({ entries, total: entries.length }))
  })
  await page.goto('/tools/sftp')
  await expect(page.getByRole('button', { name: '工具中心', exact: true })).toHaveAttribute('aria-current', 'true')
  await expect(page.getByText('交易核对结果.txt')).toBeVisible()
  await expect(page.locator('.el-loading-mask:visible')).toHaveCount(0)
  await page.screenshot({ path: testInfo.outputPath('single.png'), animations: 'disabled' })
  await page.locator('aside .link').filter({ hasText: 'archive.example.test' }).click()
  await page.getByRole('button', { name: '双窗口' }).click()
  await expect(page.getByText('周报.xlsx')).toBeVisible()
  await expect(page.getByText('report.dat', { exact: true })).toBeVisible()
  await expect(page.locator('.el-loading-mask:visible')).toHaveCount(0)
  await page.screenshot({ path: testInfo.outputPath('split.png'), animations: 'disabled' })
})
