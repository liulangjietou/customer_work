import { expect, test } from './fixtures/adminTestFixture'

const ok = (data: unknown) => ({ code: 0, data })
const agent = { id: 1, agentCode: 'service-agent', agentName: '客服智能体', status: 1 }

for (const viewport of [{ width: 1440, height: 900 }, { width: 390, height: 844 }])
  test(`新建企业微信机器人按加密回调提交 ${viewport.width}`, async ({ page }, testInfo) => {
    const writes: Record<string, unknown>[] = []
    await page.setViewportSize(viewport)
    await page.route('**/api/auth/permissions', (r) => r.fulfill({ json: ok(['channel-robot:view', 'channel-robot:add', 'agent:view']) }))
    await page.route('**/api/aiconfig/agent?*', (r) => r.fulfill({ json: ok({ total: 1, list: [agent] }) }))
    await page.route('**/api/channel-robots', (r) => { writes.push(r.request().postDataJSON()); return r.fulfill({ json: ok(null) }) })
    await page.goto('/aiconfig/channel-robot')
    await expect(page.getByText('企业微信接入指引')).toBeVisible()
    await page.getByRole('button', { name: '新增机器人' }).click()

    const dialog = page.getByRole('dialog', { name: '新建渠道机器人' })
    await dialog.locator('.el-form-item').filter({ hasText: '渠道类型' }).locator('.el-select__wrapper').click()
    await page.getByRole('option', { name: '企业微信' }).click()
    await dialog.getByLabel('机器人名称').fill('企微客服')
    await dialog.getByLabel('应用标识').fill('ww01')
    await dialog.getByLabel('AppSecret', { exact: true }).fill('secret')
    await dialog.getByLabel('回调 Token').fill('token-1')
    await dialog.locator('.el-form-item').filter({ hasText: '绑定智能体' }).locator('.el-select__wrapper').click()
    await page.getByRole('option', { name: '客服智能体' }).click()
    await expect(dialog.getByText('回调模式')).toHaveCount(0)

    const save = dialog.getByRole('button', { name: /保存/ })
    await save.click()
    await expect(dialog.getByText('格式应为 CorpID:AgentId，AgentId 为数字')).toBeVisible()
    await dialog.getByLabel('应用标识').fill('ww01:1000002')
    await save.click()
    await expect(page.getByText('加密回调必须填写 EncodingAESKey')).toBeVisible()
    expect(writes).toHaveLength(0)

    await page.screenshot({ path: testInfo.outputPath(`wecom-robot-${viewport.width}.png`) })
    await dialog.getByLabel('EncodingAESKey').fill('A'.repeat(43))
    await save.click()
    await expect(dialog).toBeHidden()
    expect(writes).toEqual([expect.objectContaining({
      channelType: 'wecom', appKey: 'ww01:1000002', robotCode: 'token-1', callbackMode: 'safe', encodingAesKey: 'A'.repeat(43),
    })])
  })
