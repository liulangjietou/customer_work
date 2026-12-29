import sha256 from 'crypto-js/sha256'
import { getChatReceipt, getChatSessionMessages } from '@/api/chat'
import type { ChatMessage } from '@/store/chatConversations'
import { presentChatHistory } from './chatMessagePresentation'
import type { WorkspaceReceipt } from './workspaceMessageAcceptance'

interface Turn {
  sessionId: string
  clientMessageId: string
}

export interface LiveChatTurn extends Turn {
  acceptedAtMs: number
}

export interface SharedChatTurn {
  changed(): void
  finish(): void
}

export type ChatWindowUpdate =
  | { kind: 'snapshot'; messages: ChatMessage[]; streaming: boolean }
  | { kind: 'reply'; reply: ChatMessage }
  | { kind: 'disconnected' }

type Frame = { revision: number; update?: ChatWindowUpdate }

// 只在有查看窗口时读取增量。由查看方驱动，原窗口退到后台暂停动画帧时仍能响应。
const FOLLOW_INTERVAL_MS = 600
const SOURCE_TIMEOUT_MS = 10_000

/** Vue 代理不能直接做结构化克隆。只复制展示消息，不传草稿、附件原文、本地地址和审批控件。 */
function copyForViewer(update: ChatWindowUpdate): ChatWindowUpdate {
  return JSON.parse(JSON.stringify(update, (key, value) =>
    key === 'previewUrl' || key === 'plans' ? undefined : value,
  ))
}

/** 受限浏览器可能暴露了构造器却禁止建通道；此时仍可从服务端打开历史。 */
function openChannel(name: string) {
  try {
    return new BroadcastChannel(name)
  } catch {
    return undefined
  }
}

/**
 * 同登录、同智能体的发现通道只交换标识。查看方先通过当前租户下的本人回执校验，
 * 再加入本轮数据通道。通道跟随 Store 的登录生命周期，不把正文或令牌写入浏览器存储。
 */
export function connectChatWindows(
  agentCode: string,
  token: string,
  receive: (turn: LiveChatTurn, update: ChatWindowUpdate) => void,
) {
  if (!token || typeof window === 'undefined' || !window.BroadcastChannel) return
  const scope = 'workspace-chat:' + sha256(token).toString() + ':' + agentCode
  const discovery = openChannel(scope)
  if (!discovery) return
  const sources = new Map<string, { turn: Turn; channel: BroadcastChannel }>()
  const followers = new Map<string, () => void>()
  let closed = false

  /** 原窗口关闭或恰好在加入时完成，只按回执中的助手消息标识回读，绝不重发原请求。 */
  async function recover(turn: LiveChatTurn, known?: WorkspaceReceipt) {
    const { sessionId, clientMessageId } = turn
    try {
      const receipt = known ?? await getChatReceipt(agentCode, sessionId, clientMessageId)
      if (closed) return
      const terminal = receipt.terminal
      if (receipt.clientMessageId === clientMessageId && terminal?.historySaved && terminal.messageId) {
        const history = await getChatSessionMessages(agentCode, sessionId)
        if (closed) return
        if (history.some(m => m.role === 'assistant' && m.id === terminal.messageId)) {
          receive(turn, { kind: 'snapshot', messages: presentChatHistory(history), streaming: false })
          return
        }
      }
    } catch {
      // 无法确认结果时保留已经显示的内容，让查看方按断线处理。
    }
    if (!closed) receive(turn, { kind: 'disconnected' })
  }

  function subscribe(turn: LiveChatTurn) {
    const channel = openChannel(scope + ':' + turn.clientMessageId)
    if (!channel) return
    let revision = -1
    let awaitingSince = 0
    const close = () => {
      clearInterval(timer)
      channel.close()
      followers.delete(turn.clientMessageId)
    }
    const read = () => {
      // 从未应答的请求开始计时，不能把查看窗口自身被浏览器休眠的时间算成对端断线。
      if (awaitingSince && Date.now() - awaitingSince > SOURCE_TIMEOUT_MS) {
        close()
        void recover(turn)
        return
      }
      awaitingSince ||= Date.now()
      channel.postMessage({ read: revision })
    }
    const timer = setInterval(read, FOLLOW_INTERVAL_MS)
    followers.set(turn.clientMessageId, close)
    channel.onmessage = ({ data }: MessageEvent<Frame>) => {
      if (closed || !Number.isInteger(data?.revision)) return
      awaitingSince = 0
      if (!data.update || data.revision <= revision) return
      if (revision < 0 && data.update.kind !== 'snapshot') return
      revision = data.revision
      if (data.update.kind === 'snapshot' && !data.update.streaming) close()
      receive(turn, data.update)
    }
    read()
  }

  async function follow(turn: Turn) {
    const { sessionId, clientMessageId } = turn
    if (followers.has(clientMessageId) || sources.has(clientMessageId)) return
    followers.set(clientMessageId, () => {})
    let receipt: WorkspaceReceipt
    try {
      receipt = await getChatReceipt(agentCode, sessionId, clientMessageId)
    } catch {
      // 当前主体无权查看或无法确认受理时，只沿用服务端历史。
      return
    } finally {
      followers.delete(clientMessageId)
    }
    if (closed || receipt?.clientMessageId !== clientMessageId
      || !Number.isFinite(receipt.acceptedAtMs) || receipt.acceptedAtMs <= 0) return
    const live = { ...turn, acceptedAtMs: receipt.acceptedAtMs }
    if (receipt.terminal) await recover(live, receipt)
    else subscribe(live)
  }

  discovery.onmessage = ({ data }: MessageEvent<Turn | null>) => {
    if (data === null) {
      for (const { turn } of sources.values()) discovery.postMessage(turn)
    } else if (data?.sessionId && data.clientMessageId) {
      void follow(data)
    }
  }
  discovery.postMessage(null)

  return {
    /** 首次读取和终态发完整记录。生成期间只发有变化的末条回复，空闲时仅返回版本号。 */
    publish(turn: Turn, read: () => ChatMessage[]): SharedChatTurn | undefined {
      const channel = openChannel(scope + ':' + turn.clientMessageId)
      if (!channel) return
      let revision = 0
      let observed = false
      channel.onmessage = ({ data }) => {
        if (!Number.isInteger(data?.read)) return
        observed = true
        const frame: Frame = { revision }
        if (data.read !== revision) {
          const messages = read()
          frame.update = copyForViewer(data.read < 0
            ? { kind: 'snapshot', messages, streaming: true }
            : { kind: 'reply', reply: messages[messages.length - 1] })
        }
        channel.postMessage(frame)
      }
      sources.set(turn.clientMessageId, { turn, channel })
      discovery.postMessage(turn)
      return {
        changed() { revision++ },
        finish() {
          if (closed) return
          if (observed) channel.postMessage({
            revision: revision + 1,
            update: copyForViewer({ kind: 'snapshot', messages: read(), streaming: false }),
          })
          channel.close()
          sources.delete(turn.clientMessageId)
        },
      }
    },
    close() {
      closed = true
      discovery.close()
      for (const { channel } of sources.values()) channel.close()
      for (const close of followers.values()) close()
      sources.clear()
      followers.clear()
    },
  }
}
