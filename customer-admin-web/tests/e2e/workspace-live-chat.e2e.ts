import type { Page } from '@playwright/test'
import { expect, test } from './fixtures/adminTestFixture'

const workspace = '/workspace/java-assistant'
const panel = (page: Page) => page.locator('.chat-panel')
const composer = (page: Page) => panel(page).getByRole('textbox', { name: '消息内容' })
const question = '请汇总本周的待处理事项'
const previous = '上次已保存的问题'
const partial = '正在核对清单'
const finished = '，全部核对完毕。'
const acceptedAtMs = 1798500000000

/** 只替换原窗口的流式传输，保留真实的 SSE 解析、路由、Pinia 和窗口间通信。 */
async function startTurn(page: Page, sessionId?: string) {
  await page.addInitScript(({ partial, acceptedAtMs }) => {
    const fetch = window.fetch.bind(window)
    window.fetch = async (input, init) => {
      if (!String(input).endsWith('/chat/stream')) return fetch(input, init)
      const { clientMessageId } = JSON.parse(String(init?.body))
      const stream = new ReadableStream({
        start(controller) {
          const emit = (event: string, data: string) =>
            controller.enqueue(new TextEncoder().encode(`event: ${event}\ndata: ${data}\n\n`))
          emit('accepted', JSON.stringify({ clientMessageId, acceptedAtMs }))
          emit('node:thinking_start', '开始思考')
          emit('message', partial)
          window.addEventListener('append-test-chunk', () => emit('message', '和附件'))
          window.addEventListener('finish-test-turn', (event) => {
            emit('message', (event as CustomEvent<string>).detail)
            emit('terminal', JSON.stringify({
              phase: 'FINAL', turnId: 'turn', messageId: 'answer', historySaved: true,
            }))
            emit('done', '[DONE]')
            controller.close()
          }, { once: true })
        },
      })
      return new Response(stream, { headers: { 'Content-Type': 'text/event-stream' } })
    }
  }, { partial, acceptedAtMs })
  if (sessionId) await installHistory(page)
  await page.goto(sessionId ? `${workspace}?sessionId=${sessionId}&mode=chat` : workspace)
  if (sessionId) await expect(panel(page).locator('.message-row.user')).toHaveText([previous])
  await composer(page).fill(question)
  await panel(page).getByRole('button', { name: '发送', exact: true }).click()
  await expect(panel(page).getByText(partial, { exact: true })).toBeVisible()
  await composer(page).fill('原窗口未发送的私人草稿')
}

async function installHistory(page: Page, allowReceipt = true) {
  await page.route('**/api/workspace/*/chat/sessions?*', route => route.fulfill({ json: {
    code: 0, data: { total: 1, pageNum: 1, pageSize: 20, list: [
      { sessionId: 'previous', preview: previous, messageCount: 1, lastMessageTime: '2026-12-20' },
    ] },
  } }))
  await page.route('**/api/workspace/*/chat/sessions/*/messages', route => route.fulfill({ json: {
    code: 0, data: route.request().url().includes('/previous/') ? [
      { id: 'old', role: 'user', text: previous, attachments: [] },
    ] : [],
  } }))
  await page.route('**/api/workspace/*/chat/sessions/*/receipts/*', route => route.fulfill({
    json: allowReceipt
      ? { code: 0, data: { clientMessageId: route.request().url().split('/').pop(), acceptedAtMs } }
      : { code: 30003, message: '消息受理记录不存在' },
  }))
  await page.route('**/api/workspace/*/vibecoding/files?*', route => route.fulfill({ json: { code: 0, data: [] } }))
}

for (const entry of ['复制地址', '新开工作台'] as const) {
  test(`${entry}能看到尚未入库的首轮对话和后续结果，草稿互不覆盖`, async ({ page, context }) => {
    await startTurn(page)
    const viewer = await context.newPage()
    await installHistory(viewer)
    await viewer.goto(entry === '复制地址' ? page.url() : workspace)
    await expect(panel(viewer).locator('.message-row.user')).toHaveText([question])
    await expect(panel(viewer).getByText(partial, { exact: true })).toBeVisible()
    await expect(panel(viewer).getByText('实时输出')).toBeVisible()
    await expect(composer(viewer)).toHaveValue('')
    await composer(viewer).fill('新窗口草稿')
    await expect(panel(viewer).getByRole('button', { name: '发送', exact: true })).toHaveCount(0)
    expect(new URL(page.url()).searchParams.get('sessionId')).toBeTruthy()
    await page.evaluate(() => window.dispatchEvent(new Event('append-test-chunk')))
    await expect(panel(viewer).getByText(partial + '和附件', { exact: true })).toBeVisible()
    await page.evaluate(text => window.dispatchEvent(new CustomEvent('finish-test-turn', { detail: text })), finished)
    await expect(panel(viewer).getByText(partial + '和附件' + finished, { exact: true })).toBeVisible()
    await expect(panel(viewer).getByText('最终结果', { exact: true })).toBeVisible()
    await expect(panel(viewer).getByRole('button', { name: '发送', exact: true })).toBeEnabled()
    await expect(composer(viewer)).toHaveValue('新窗口草稿')
    await expect(composer(page)).toHaveValue('原窗口未发送的私人草稿')
    await expect(panel(viewer).locator('.message-row.user')).toHaveCount(1)
  })
}

test('同一会话的历史只到上一轮时显示完整对话，新建后不被旧窗口拉回', async ({ page, context }) => {
  await startTurn(page, 'previous')
  const viewer = await context.newPage()
  await installHistory(viewer)
  await viewer.goto(page.url())
  await expect(panel(viewer).locator('.message-row.user')).toHaveText([previous, question])
  await expect(panel(viewer).getByText(partial, { exact: true })).toBeVisible()
  await expect(viewer.locator('.session-select:visible').filter({ hasText: previous })).toContainText('3 条')
  await viewer.getByRole('button', { name: '新建会话', exact: true }).click()
  await expect(viewer).toHaveURL(/\/workspace\/java-assistant$/)
  await composer(viewer).fill('新建的对话')
  await page.evaluate(text => window.dispatchEvent(new CustomEvent('finish-test-turn', { detail: text })), finished)
  await expect(viewer.locator('.session-select:visible').filter({ hasText: previous })).not.toContainText('进行中')
  await expect(panel(viewer).locator('.message-row')).toHaveCount(0)
  await expect(composer(viewer)).toHaveValue('新建的对话')
  await viewer.locator('.session-select:visible').filter({ hasText: previous }).click()
  await expect(panel(viewer).getByText(partial + finished, { exact: true })).toBeVisible()
  await expect(viewer).toHaveURL(/sessionId=previous/)
})

test('显式历史链接优先于其它窗口的任务，仍可从侧栏找回进行中的首轮', async ({ page, context }) => {
  await startTurn(page)
  const viewer = await context.newPage()
  await installHistory(viewer)
  await viewer.goto(`${workspace}?sessionId=previous&mode=chat`)
  const running = viewer.locator('.session-select:visible').filter({ hasText: question })
  await expect(running).toContainText('进行中')
  await expect(panel(viewer).locator('.message-row.user')).toHaveText([previous])
  await running.click()
  await expect(panel(viewer).locator('.message-row.user')).toHaveText([question])
  await expect(viewer).toHaveURL(page.url())
})

test('当前租户无法核对本人回执时，不接收其它窗口的消息', async ({ page, context }) => {
  await startTurn(page)
  const viewer = await context.newPage()
  await installHistory(viewer, false)
  const checked = viewer.waitForResponse(response => response.url().includes('/receipts/'))
  await viewer.goto(workspace)
  await checked
  await expect(panel(viewer).locator('.message-row.user')).toHaveText([previous])
  await expect(viewer.getByText(question, { exact: true })).toHaveCount(0)
  await expect(viewer.getByText(partial, { exact: true })).toHaveCount(0)
})
