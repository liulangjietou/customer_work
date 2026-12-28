import type { Page } from '@playwright/test'
import { expect, test } from './fixtures/adminTestFixture'

const connection = {
  id: 1,
  name: '对账主机',
  groupName: '生产',
  host: 'files.example.test',
  port: 22,
  username: 'user',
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
const file = {
  name: 'repayment.csv',
  path: '/repayment.csv',
  size: 3000,
  directory: false,
  modifiedAt: 1800000000000,
  permissions: '644',
  uid: 1,
  gid: 1,
}
const preview = {
  kind: 'text',
  size: 3000,
  charset: 'UTF-8',
  text: '订单,金额\r\n001233,23.00',
  revision: 'revision1',
  editable: true,
  offset: 0,
  more: false,
}
const ok = (data: unknown) => ({ json: { code: 0, data } })
async function setup(page: Page, readOnly = false) {
  await page.route('**/api/auth/permissions', (route) =>
    route.fulfill(ok(readOnly ? ['sftp:view'] : ['sftp:view', 'sftp-admin:create'])),
  )
  await page.route('**/api/sftp/connections', (route) =>
    route.fulfill(
      ok(
        readOnly
          ? [{ ...connection, owner: false, permissions: ['READ'] }]
          : [connection, { ...connection, id: 2, name: '归档服务器', host: 'archive.example.test' }],
      ),
    ),
  )
  await page.route('**/api/sftp/list?*', (route) =>
    route.fulfill(
      ok({
        entries: [
          { ...file, name: 'backup', path: '/backup', directory: true, permissions: '755' },
          file,
          { ...file, name: 'loan.dat', path: '/loan.dat' },
          { ...file, name: 'daily.xlsx', path: '/daily.xlsx' },
        ],
        total: 4,
      }),
    ),
  )
  await page.route('**/api/sftp/preview?*', (route) => route.fulfill(ok(preview)))
  await page.goto('/tools/sftp')
  await expect(page.getByText('repayment.csv', { exact: true })).toBeVisible()
}

test('CSV 保留前导零，只读授权隐藏写入入口', async ({ page }) => {
  await setup(page, true)
  await expect(page.getByRole('button', { name: '上传' })).toHaveCount(0)
  await expect(page.getByRole('button', { name: '新建连接' })).toHaveCount(0)
  await page.getByText('repayment.csv', { exact: true }).click()
  await expect(page.getByRole('cell', { name: '001233' })).toBeVisible()
  await expect(page.getByRole('button', { name: '在线编辑' })).toHaveCount(0)
})

test('在线编辑提交修订号，重新显示保存结果和版本', async ({ page }, testInfo) => {
  await setup(page)
  await expect(page.locator('.el-loading-mask:visible')).toHaveCount(0)
  await page.screenshot({ path: testInfo.outputPath('sftp.png') })
  const saves: unknown[] = []
  await page.route('**/api/sftp/save', (route) => {
    saves.push(route.request().postDataJSON())
    return route.fulfill(ok({ ...preview, text: 'verified', revision: 'revision2' }))
  })
  await page.route('**/api/sftp/versions?*', (route) =>
    route.fulfill(
      ok([
        {
          id: 4,
          versionNo: 2,
          sizeBytes: 22,
          username: 'editor',
          remark: '验证记录',
          createdAt: '2026-01-01T12:00:00',
        },
      ]),
    ),
  )
  await page.getByText('repayment.csv', { exact: true }).click()
  await page.getByRole('button', { name: '在线编辑' }).click()
  await page.locator('.monaco-editor .view-lines').first().click()
  // Monaco 根据浏览器 UA 选择快捷键，测试机的系统可能与模拟的 Chrome 不同。
  const selectAll = await page.evaluate(() => (navigator.userAgent.includes('Macintosh') ? 'Meta+a' : 'Control+a'))
  await page.keyboard.press(selectAll)
  await page.keyboard.type('001,23')
  await page.getByRole('button', { name: '保存并生成版本' }).click()
  await expect(page.locator('.monaco-editor')).toContainText('verified')
  expect(saves).toEqual([
    { connectionId: 1, path: file.path, remark: '', revision: 'revision1', text: '001,23', charset: 'UTF-8' },
  ])
  await page.getByRole('button', { name: '历史版本' }).click()
  await expect(page.getByText('验证记录')).toBeVisible()
})

test('双窗口在不同连接间复制文件', async ({ page }, testInfo) => {
  await setup(page)
  const transfers: unknown[] = []
  await page.route('**/api/sftp/transfer', (route) => {
    transfers.push(route.request().postDataJSON())
    return route.fulfill(ok('/repayment.csv'))
  })
  await page.getByText('归档服务器', { exact: false }).first().click()
  await page.getByRole('button', { name: '双窗口' }).click()
  await expect(page.getByText('repayment.csv', { exact: true })).toHaveCount(2)
  await expect(page.locator('.el-loading-mask:visible')).toHaveCount(0)
  await page.screenshot({ path: testInfo.outputPath('split.png') })
  const first = page.locator('.pane').first()
  await first.getByRole('row').filter({ hasText: 'repayment.csv' }).locator('.el-checkbox').click()
  await first.getByRole('button', { name: '复制到另一侧' }).click()
  await page.getByRole('button', { name: '开始传输' }).click()
  await expect(page.locator('.queue')).toContainText('已完成')
  expect(transfers).toEqual([
    {
      connectionId: 1,
      path: '/repayment.csv',
      targetConnectionId: 2,
      target: '/repayment.csv',
      move: false,
      conflict: 'rename',
    },
  ])
})

test('按日期模板切目录，Excel 切换工作表', async ({ page }) => {
  await setup(page)
  await page.locator('.files .el-select').first().click()
  await page.getByRole('option', { name: '日期目录' }).click()
  const loaded = page.waitForRequest((r) => new URL(r.url()).searchParams.get('path') === '/daily/20260307')
  await page.getByLabel('目录日期').fill('2026-03-07')
  await loaded
  await expect(page.getByRole('button', { name: '20260307', exact: true })).toBeVisible()
  await page.route('**/api/sftp/preview?*', (route) => {
    const sheet = new URL(route.request().url()).searchParams.get('sheet')
    return route.fulfill(
      ok({
        ...preview,
        kind: 'excel',
        editable: false,
        sheets: ['汇总', '清单'],
        rows: [[sheet === '1' ? '行二' : '行一']],
      }),
    )
  })
  await page.getByText('daily.xlsx', { exact: true }).click()
  await expect(page.getByText('行一', { exact: true })).toBeVisible()
  await page.getByRole('dialog').locator('.el-select').first().click()
  await page.getByRole('option', { name: '清单' }).click()
  await expect(page.getByText('行二', { exact: true })).toBeVisible()
  await expect(page.getByRole('button', { name: '在线编辑' })).toHaveCount(0)
})

test('获取主机指纹后必须确认，RSA 私钥仅在测试和保存时提交', async ({ page }) => {
  await setup(page)
  await page.route('**/api/sftp/subjects', (route) => route.fulfill(ok({ users: [], roles: [] })))
  const probes: unknown[] = []
  await page.route('**/api/sftp/connections/fingerprint', (route) => {
    probes.push(route.request().postDataJSON())
    return route.fulfill(ok('SHA256:host'))
  })
  await page.getByRole('button', { name: '新建连接' }).click()
  const dialog = page.getByRole('dialog')
  await dialog.getByLabel('连接名称').fill('测试')
  await dialog.getByLabel('域名或 IP').fill('data.example.test')
  await dialog.getByLabel('用户名').fill('tester')
  await dialog.getByText('RSA 私钥').click()
  await dialog.getByPlaceholder('粘贴 PEM 或 OpenSSH 私钥').fill('fixture-only')
  await dialog.getByRole('button', { name: '获取指纹' }).click()
  await expect(dialog.getByText('SHA256:host')).toBeVisible()
  await expect(dialog.getByRole('button', { name: '保存', exact: true })).toBeDisabled()
  await dialog.getByText('核对一致，使用此指纹').click()
  await expect(dialog.getByRole('button', { name: '保存', exact: true })).toBeEnabled()
  expect(probes).toEqual([{ host: 'data.example.test', port: 22 }])
})

test('编辑连接时主机不可改，仍可打开白名单，关闭后保留待改密码', async ({ page }) => {
  const reads: string[] = []
  await page.route('**/api/sftp/subjects', (route) => route.fulfill(ok({ users: [], roles: [] })))
  await page.route('**/api/sftp/allowlist', (route) => {
    reads.push(route.request().method())
    return route.fulfill(ok({ enabled: false, hosts: ['archive.example.test'], revision: 4 }))
  })
  await setup(page)
  await page.getByRole('button', { name: '对账主机 设置' }).click()
  await page.getByRole('menuitem', { name: '编辑与授权' }).click()
  const form = page.getByRole('dialog', { name: '编辑连接' })
  await expect(form.getByLabel('域名或 IP')).toBeDisabled()
  await form.getByLabel('登录密码').fill('fixture-only')
  await form.getByRole('button', { name: '配置白名单' }).click()
  const policy = page.getByRole('dialog', { name: '内网白名单' })
  await expect(policy.getByRole('textbox')).toHaveValue('archive.example.test')
  await policy.getByRole('button', { name: '关闭', exact: true }).last().click()
  await expect(policy).toHaveCount(0)
  await expect(form.getByLabel('登录密码')).toHaveValue('fixture-only')
  expect(reads).toEqual(['GET'])
})
