import { createPinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import type { ChatMessageVO } from '@/types/api'
import type { SseHandlers } from '@/utils/sse'
import type { WorkspaceReceipt } from '@/utils/workspaceMessageAcceptance'
import { useChatConversationsStore } from './chatConversations'

const api = vi.hoisted(() => ({
  streamChat: vi.fn(),
  getChatReceipt: vi.fn(),
  getChatSessionMessages: vi.fn(),
  interruptChat: vi.fn(),
}))
vi.mock('@/api/chat', () => api)

/** 在同一虚拟时钟下连接独立 Pinia，模拟只投递给同名其它窗口的浏览器消息。 */
class TestChannel {
  static channels = new Set<TestChannel>()
  name: string
  onmessage?: (event: { data: unknown }) => void

  constructor(name: string) {
    this.name = name
    TestChannel.channels.add(this)
  }

  postMessage(data: unknown) {
    for (const peer of TestChannel.channels) {
      if (peer === this || peer.name !== this.name) continue
      const copy = structuredClone(data)
      void Promise.resolve().then(() => peer.onmessage?.({ data: copy }))
    }
  }

  close() {
    this.onmessage = undefined
    TestChannel.channels.delete(this)
  }
}

const agent = 'assistant'
const previous: ChatMessageVO = {
  id: 'old', role: 'user', text: '以往的提问', timestamp: '2026-12-01', attachments: [],
}
const stores: ReturnType<typeof useChatConversationsStore>[] = []

function deferred<T>() {
  let resolve!: (value: T) => void
  const promise = new Promise<T>(done => { resolve = done })
  return { promise, resolve }
}

function openWindow(token = 'test-login') {
  const store = useChatConversationsStore(createPinia())
  stores.push(store)
  store.ensureAgent(agent)
  store.connectWindows(agent, token)
  return store
}

function startTurn(store: ReturnType<typeof openWindow>, accept = true) {
  const conv = store.activeOf(agent)!
  conv.input = '正在处理的问题'
  conv.attachments = [{
    localId: 'upload', id: 'file', name: '表格', content: '附件解析原文', status: 'success', previewUrl: 'blob:local',
  }]
  store.send(agent, () => '拼接材料后的请求')
  const [, request, handlers] = api.streamChat.mock.lastCall!
  const stream = handlers as SseHandlers
  const receipt: WorkspaceReceipt = { clientMessageId: request.clientMessageId, acceptedAtMs: Date.now() }
  api.getChatReceipt.mockResolvedValue(receipt)
  if (accept) stream.onEvent({ event: 'accepted', data: JSON.stringify(receipt) })
  stream.onEvent({ event: 'message', data: '片段' })
  return { conv, receipt, stream }
}

const settle = () => vi.advanceTimersByTimeAsync(0)

beforeEach(() => {
  vi.useFakeTimers()
  vi.stubGlobal('window', { BroadcastChannel: TestChannel })
  vi.stubGlobal('BroadcastChannel', TestChannel)
  vi.resetAllMocks()
  api.streamChat.mockReturnValue(() => {})
})

afterEach(() => {
  for (const store of stores.splice(0)) store.resetForLogin()
  expect(TestChannel.channels.size).toBe(0)
  expect(vi.getTimerCount()).toBe(0)
  vi.unstubAllGlobals()
  vi.useRealTimers()
})

describe('跨窗口恢复进行中的对话', () => {
  it('受理前不共享，受理后仅带展示消息，别的登录无法发现本轮', async () => {
    const sender = openWindow()
    const { conv, stream, receipt } = startTurn(sender, false)
    const viewer = openWindow()
    const other = openWindow('different-login')
    await settle()
    expect(api.getChatReceipt).not.toHaveBeenCalled()
    expect(viewer.activeOf(agent)?.messages).toHaveLength(0)
    stream.onEvent({ event: 'accepted', data: JSON.stringify(receipt) })
    conv.input = '新草稿'
    await settle()
    expect(api.getChatReceipt).toHaveBeenCalledTimes(1)
    expect(other.liveSessionsOf(agent)).toEqual([])
    const mirrored = viewer.activeOf(agent)!
    expect(mirrored.sessionId).toBe(conv.sessionId)
    expect(mirrored.messages.map(m => m.text)).toEqual(['正在处理的问题', '片段'])
    expect(mirrored.messages[0].attachments?.[0].fileName).toBe('表格')
    expect(JSON.stringify(mirrored)).not.toMatch(/新草稿|拼接材料|附件解析原文|blob:local/)
    expect(mirrored.pendingMessage).toBeNull()
    expect(api.streamChat).toHaveBeenCalledTimes(1)
  })

  it('历史响应迟到也不能覆盖已经同步的本轮，切换窗口不重复发送', async () => {
    const { conv, stream } = startTurn(openWindow())
    const viewer = openWindow()
    const history = deferred<ChatMessageVO[]>()
    api.getChatSessionMessages.mockReturnValueOnce(history.promise)
    const opening = viewer.openSession(agent, conv.sessionId)
    await settle()
    history.resolve([previous])
    await opening
    const mirrored = viewer.activeOf(agent)!
    expect(mirrored.streaming).toBe(true)
    expect(mirrored.messages.at(-1)?.text).toBe('片段')
    mirrored.input = '另一条消息'
    viewer.send(agent, (_, text) => text)
    expect(api.streamChat).toHaveBeenCalledTimes(1)
    stream.onEvent({ event: 'terminal', data: JSON.stringify({ phase: 'STOPPED' }) })
    stream.onComplete?.()
    await settle()
    expect(mirrored.interrupted).toBe(true)
    expect(mirrored.streaming).toBe(false)
    expect(mirrored.input).toBe('另一条消息')
  })

  it.each(['新建', '草稿', '附件'])('等待首屏历史时的%s不能被迟到消息抢走', async choice => {
    const viewer = openWindow()
    const history = deferred<ChatMessageVO[]>()
    api.getChatSessionMessages.mockReturnValueOnce(history.promise)
    const opening = viewer.openSession(agent, 'old-session', true)
    const original = viewer.activeOf(agent)!
    if (choice === '新建') viewer.newSession(agent)
    if (choice === '草稿') original.input = '未发送'
    if (choice === '附件') original.attachments.push({ localId: 'f', name: '附件', content: '', status: 'uploading' })
    startTurn(openWindow())
    await settle()
    history.resolve([previous])
    await opening
    expect(viewer.activeOf(agent)).toBe(original)
    expect(original.messages).toHaveLength(0)
    expect(viewer.liveSessionsOf(agent)).toHaveLength(1)
  })

  it.each([true, false])('原窗口关闭后核对回执和消息标识，匹配为 %s', async matches => {
    const sender = openWindow()
    const { receipt } = startTurn(sender)
    const viewer = openWindow()
    await settle()
    const conv = viewer.activeOf(agent)!
    expect(conv.streaming).toBe(true)
    sender.resetForLogin()
    api.getChatReceipt.mockResolvedValue({ ...receipt, terminal: { historySaved: true, messageId: 'reply' } })
    api.getChatSessionMessages.mockResolvedValue([previous, {
      ...previous, role: 'assistant', id: matches ? 'reply' : 'different', text: '结果', phase: 'FINAL',
    }])
    await vi.advanceTimersByTimeAsync(12_000)
    expect(conv.streaming).toBe(false)
    expect(conv.messages.at(-1)).toMatchObject(matches
      ? { phase: 'FINAL', text: '结果' }
      : { phase: 'UNKNOWN', text: '片段' })
    expect(api.streamChat).toHaveBeenCalledTimes(1)
  })

  it('登录重置后迟到的回执不能让旧会话重新出现', async () => {
    const { receipt } = startTurn(openWindow())
    const delayed = deferred<WorkspaceReceipt>()
    api.getChatReceipt.mockReturnValueOnce(delayed.promise)
    const viewer = openWindow()
    await settle()
    expect(api.getChatReceipt).toHaveBeenCalledOnce()
    viewer.resetForLogin()
    delayed.resolve(receipt)
    await settle()
    expect(viewer.byAgent).toEqual({})
  })
})
