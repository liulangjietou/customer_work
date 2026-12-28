import type { Page } from '@playwright/test'
import { expect, test } from './fixtures/adminTestFixture'

const ok = (data: unknown) => ({ json: { code: 0, data } })
const endpoint = '**/api/sftp/allowlist'

async function visit(page: Page, admin = true) {
  await page.route('**/api/auth/permissions', (route) =>
    route.fulfill(ok(admin ? ['sftp:view', 'sftp-admin:create'] : ['sftp:view'])),
  )
  await page.goto('/tools/sftp')
  await expect(page.getByText(admin ? '添加一台服务器，开始浏览远程文件' : '暂无可用连接，请联系管理员授权')).toBeVisible()
  return page.getByRole('button', { name: '内网白名单' })
}

test('没有配置服务器也能打开白名单，按需加载，切换校验并保留名单与服务端修订号', async ({ page }, info) => {
  const writes: unknown[] = []
  let reads = 0
  let saved = { enabled: false, hosts: [] as string[], revision: 0 }
  await page.route(endpoint, (route) => {
    if (route.request().method() === 'PUT') {
      const body = route.request().postDataJSON()
      writes.push(body)
      saved = { ...body, hosts: body.hosts.map((s: string) => s.toLowerCase()), revision: saved.revision + 1 }
    } else reads++
    return route.fulfill(ok(saved))
  })
  await page.setViewportSize({ width: 1440, height: 930 })
  const open = await visit(page)
  expect(reads).toBe(0)
  await open.click()
  const dialog = page.getByRole('dialog')
  const toggle = dialog.getByRole('switch')
  const input = dialog.getByRole('textbox')
  const save = dialog.getByRole('button', { name: '保存' })
  await expect(toggle).not.toBeChecked()
  await expect(save).toBeDisabled()
  await dialog.locator('.el-switch').click()
  await expect(dialog.getByText(/将禁止所有内网连接/)).toBeVisible()
  await input.fill(' Files.example.test,10.0.0.20\n10.0.0.20\narchive.example.test')
  await save.click()
  await expect(input).toHaveValue('files.example.test\n10.0.0.20\narchive.example.test')
  await expect(save).toBeDisabled()
  await dialog.getByRole('button', { name: '关闭', exact: true }).last().click()
  await open.click()
  await expect(toggle).toBeChecked()
  expect(reads).toBe(2)
  await expect(page.locator('.el-message')).toHaveCount(0)
  await page.screenshot({ path: info.outputPath('allowlist.png'), animations: 'disabled' })
  await dialog.locator('.el-switch').click()
  await save.click()
  await expect(page.getByText('白名单已保存，下次连接生效')).toBeVisible()
  await expect(save).toBeDisabled()
  expect(writes).toEqual([
    { enabled: true, hosts: ['Files.example.test', '10.0.0.20', 'archive.example.test'], revision: 0 },
    { enabled: false, hosts: ['files.example.test', '10.0.0.20', 'archive.example.test'], revision: 1 },
  ])
})

test('只有 sftp:view 权限时隐藏入口且不读取白名单', async ({ page }) => {
  let count = 0
  await page.route(endpoint, (route) => {
    count++
    return route.fulfill(ok({}))
  })
  await expect(await visit(page, false)).toHaveCount(0)
  expect(count).toBe(0)
})

test('加载失败不能误保存，刷新后可重试，保存冲突保留输入，空名单需确认', async ({ page }) => {
  const writes: unknown[] = []
  let reads = 0
  await page.route(endpoint, (route) => {
    if (route.request().method() === 'GET') {
      if (!reads++) return route.fulfill({ json: { code: 40000, message: '读取失败' } })
      return route.fulfill(ok({ enabled: false, hosts: [], revision: 8 }))
    }
    writes.push(route.request().postDataJSON())
    if (writes.length === 1) return route.fulfill({ json: { code: 40000, message: '配置已更新' } })
    return route.fulfill(ok({ enabled: true, hosts: [], revision: 9 }))
  })
  await (await visit(page)).click()
  const dialog = page.getByRole('dialog')
  const save = dialog.getByRole('button', { name: '保存' })
  await expect(dialog.getByText(/读取失败/)).toBeVisible()
  await expect(save).toBeDisabled()
  await dialog.getByText('重新加载').click()
  await dialog.locator('.el-switch').click()
  await dialog.getByRole('textbox').fill('files.example.test')
  await save.click()
  await expect(dialog.getByText(/配置已更新/)).toBeVisible()
  await expect(dialog.getByRole('textbox')).toHaveValue('files.example.test')
  await dialog.getByRole('textbox').fill('')
  page.once('dialog', d => d.dismiss())
  await save.click()
  expect(writes).toHaveLength(1)
  page.once('dialog', d => d.accept())
  await save.click()
  await expect(page.getByText('白名单已保存，下次连接生效')).toBeVisible()
  await expect(save).toBeDisabled()
  expect(writes[1]).toEqual({ enabled: true, hosts: [], revision: 8 })
})

test('新建连接时可配置白名单，手工保存后保留主机、账号和私钥，不自动加入当前主机', async ({ page }, info) => {
  const writes: unknown[] = []
  await page.route('**/api/sftp/subjects', (route) => route.fulfill(ok({ users: [], roles: [] })))
  await page.route(endpoint, (route) => {
    if (route.request().method() === 'GET') return route.fulfill(ok({ enabled: true, hosts: [], revision: 2 }))
    const body = route.request().postDataJSON()
    writes.push(body)
    return route.fulfill(ok({ ...body, revision: 3 }))
  })
  await page.setViewportSize({ width: 1440, height: 990 })
  await visit(page)
  await page.getByRole('button', { name: '新建连接' }).click()
  const form = page.getByRole('dialog', { name: '新建连接' })
  await form.getByLabel('连接名称').fill('对账服务器')
  await form.getByLabel('域名或 IP').fill('files.example.test')
  await form.getByLabel('用户名').fill('reader')
  const configure = form.getByRole('button', { name: '配置白名单' })
  await expect(configure).toBeVisible()
  await page.screenshot({ path: info.outputPath('connection-allowlist.png'), animations: 'disabled' })
  await form.getByText('RSA 私钥').click()
  await form.getByPlaceholder('粘贴 PEM 或 OpenSSH 私钥').fill('fixture-only')
  await form.getByLabel('私钥口令').fill('example-only')
  await configure.click()
  const policy = page.getByRole('dialog', { name: '内网白名单' })
  await expect(policy.getByRole('textbox')).toHaveValue('')
  await expect(policy.getByRole('button', { name: '保存' })).toBeDisabled()
  expect(writes).toHaveLength(0)
  await policy.getByRole('textbox').fill('archive.example.test')
  await policy.getByRole('button', { name: '保存' }).click()
  await expect(page.getByText('白名单已保存，下次连接生效')).toBeVisible()
  await policy.getByRole('button', { name: '关闭', exact: true }).last().click()
  await expect(policy).toHaveCount(0)
  await expect(form.getByLabel('连接名称')).toHaveValue('对账服务器')
  await expect(form.getByLabel('域名或 IP')).toHaveValue('files.example.test')
  await expect(form.getByLabel('用户名')).toHaveValue('reader')
  await expect(form.getByPlaceholder('粘贴 PEM 或 OpenSSH 私钥')).toHaveValue('fixture-only')
  await expect(form.getByLabel('私钥口令')).toHaveValue('example-only')
  expect(writes).toEqual([{ enabled: true, hosts: ['archive.example.test'], revision: 2 }])
})
