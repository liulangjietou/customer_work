import { expect, test } from '@playwright/test'

for (const viewport of [{ width: 390, height: 844 }, { width: 1280, height: 800 }]) {
  test(`逐条删除记忆，授权与其它内容不变 ${viewport.width}`, async ({ page }, testInfo) => {
    const forgotten: unknown[] = []
    let memories = ['我的地址是杭州市余杭区文一西路 969 号，工作日请放丰巢快递柜', '偏好顺丰']
    await page.setViewportSize(viewport)
    await page.addInitScript(() => {
      localStorage.setItem('user-token', 'browser-fixture-token')
      localStorage.setItem('user-id', 'U1')
    })
    await page.route(/^http:\/\/127\.0\.0\.1:\d+\/api\//, (route) => {
      const request = route.request()
      const path = new URL(request.url()).pathname
      if (path.endsWith('/memory-consent')) {
        return route.fulfill({
          json: { granted: true, consentVersion: 'v1', grantedAtMs: 1, withdrawnAtMs: null, updatedAtMs: 1 },
        })
      }
      if (path.endsWith('/memory/forget')) {
        const body = request.postDataJSON() as { content: string }
        forgotten.push(body)
        memories = memories.filter((item) => item !== body.content)
        return route.fulfill({ json: { deleted: true } })
      }
      if (path.endsWith('/memory')) {
        return route.fulfill({
          json: { memories, facts: memories, profile: '- 住在杭州\n- 收件偏好快递柜', count: memories.length * 2 },
        })
      }
      return route.fulfill({ json: {} })
    })
    await page.goto('/profile/privacy')
    const address = page.getByRole('button', { name: /^删除记忆：我的地址/ })
    await expect(address).toHaveCount(1)
    await expect(page.getByText('收件偏好快递柜')).toBeVisible()
    await page.screenshot({ path: testInfo.outputPath(`privacy-memory-${viewport.width}.png`), fullPage: true })

    await address.click()
    await page.getByRole('dialog').getByRole('button', { name: '删除', exact: true }).click()

    await expect(address).toHaveCount(0)
    await expect(page.getByRole('button', { name: '删除记忆：偏好顺丰' })).toBeVisible()
    await expect(page.getByRole('switch', { name: '个性化记忆开关' })).toHaveAttribute('aria-checked', 'true')
    expect(forgotten).toEqual([{ content: '我的地址是杭州市余杭区文一西路 969 号，工作日请放丰巢快递柜' }])
    expect(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth)).toBe(true)
  })
}
