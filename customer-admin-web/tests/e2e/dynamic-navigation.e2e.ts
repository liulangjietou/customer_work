import { expect, test } from './fixtures/adminTestFixture'
import { buildAdminMenuTree, SQL_REPORT_PATH } from './fixtures/adminRoutes'

function businessMenuTree() {
  const tree = buildAdminMenuTree()
  const workbench = tree.find((node) => node.permCode === 'workbench')!
  const report = workbench.children.find((node) => node.path === SQL_REPORT_PATH)!
  workbench.children = workbench.children.filter((node) => node !== report)
  tree.push({
    ...workbench,
    id: 2000,
    name: '业务数据监控',
    permCode: 'business-data-monitor',
    icon: 'DataAnalysis',
    sort: 11,
    children: [{ ...report, name: '资金对账', permCode: 'audit:view' }],
  })
  return tree
}

test('业务数据监控独立展示，报表刷新、全局搜索和菜单撤权同步更新', async ({ page }) => {
  let version = 1
  const tree = businessMenuTree()
  await page.route('**/api/menu/routes', (route) => route.fulfill({ json: { code: 0, data: tree } }))
  await page.route('**/api/menu/version', (route) =>
    route.fulfill({ json: { code: 0, data: version } }),
  )
  await page.goto('/home')
  const nav = page.getByRole('navigation', { name: '智能体生命周期导航' })
  const group = nav.getByRole('button', { name: '业务数据监控', exact: true })
  const report = nav.getByRole('menuitem', { name: '资金对账', exact: true })
  await expect(nav.locator('.rail-label')).toHaveText([
    '总览', '智能体', '构建', '运营', '治理', '业务数据监控', '设置',
  ])
  await expect(group.locator('.rail-icon svg')).toBeVisible()
  await expect(report).toHaveCount(0)
  await group.click()
  await expect(report).toBeVisible()
  await group.click()
  await expect(report).toHaveCount(0)
  await group.click()
  await report.click()
  await expect(page).toHaveURL(SQL_REPORT_PATH)
  await page.reload()
  await expect(page.locator('#cw-page-title')).toHaveText('资金对账')
  await expect(group).toHaveAttribute('aria-current', 'true')
  await expect(report).toHaveClass(/is-active/)

  await page.getByRole('button', { name: '搜索菜单、智能体或配置' }).click()
  await page.getByLabel('全局导航关键词').fill('业务数据监控')
  const result = page.getByRole('option', { name: /资金对账/ })
  await expect(result.locator('.command-result-meta')).toHaveText('业务数据监控')
  tree.pop()
  version++
  await expect(result).toHaveCount(0)
  await expect(group).toHaveCount(0)
})

test('窄屏导航支持滚动至自定义一级页面，点击后关闭抽屉并保留高亮', async ({ page }) => {
  const tree = businessMenuTree()
  const group = tree.pop()!
  tree.push({ ...group.children[0], iconType: 'image', icon: '/home-cover.jpg' })
  await page.route('**/api/menu/routes', (route) => route.fulfill({ json: { code: 0, data: tree } }))
  await page.setViewportSize({ width: 390, height: 430 })
  await page.goto('/home')
  const open = page.getByRole('button', { name: '打开导航菜单' })
  await open.click()
  const drawer = page.getByRole('dialog', { name: '页面导航' })
  const report = drawer.getByRole('button', { name: '资金对账', exact: true })
  await expect(report.locator('img')).toHaveAttribute('src', '/home-cover.jpg')
  await report.click()
  await expect(page).toHaveURL(SQL_REPORT_PATH)
  await expect(drawer).toBeHidden()
  await open.click()
  await expect(report).toHaveAttribute('aria-current', 'true')
  await expect(drawer.locator('.context-pane')).toHaveCount(0)
})

test('自定义目录在桌面图标栏保留子目录，长标题不挤出导航', async ({ page }) => {
  const tree = businessMenuTree()
  const group = tree[tree.length - 1]
  group.name = '业务数据监控与分地区财务对账明细报表'
  group.children = [{ ...group, id: 2001, permCode: 'region', name: '华东区' }]
  await page.route('**/api/menu/routes', (route) => route.fulfill({ json: { code: 0, data: tree } }))
  await page.goto('/home')
  const button = page.getByRole('button', { name: group.name, exact: true })
  await expect(button).toBeVisible()
  expect(await button.evaluate((el) => el.scrollWidth <= el.clientWidth)).toBe(true)
  await page.getByRole('button', { name: '收起导航栏' }).click()
  await button.click()
  await page.getByRole('menuitem', { name: '华东区' }).click()
  await page.getByRole('menuitem', { name: '资金对账', exact: true }).click()
  await expect(page).toHaveURL(SQL_REPORT_PATH)
  await expect(page.locator('.navigation-backdrop')).toBeHidden()
  await expect(button).toHaveAttribute('aria-current', 'true')
})
