import { prepareWorkspaceMessage, confirmWorkspaceMessage, reconcileWorkspaceMessage, type PendingWorkspaceMessage } from '@/utils/workspaceMessageAcceptance'
import { disposeWorkspaceConversations } from '@/utils/workspaceConversationLifecycle'
import { defineStore } from 'pinia'
import { getChatSessionMessages, interruptChat, streamChat, getChatReceipt } from '@/api/chat'
import { generateUuid } from '@/utils/uuid'
import {
  ANSWER_KIND,
  appendChatStreamNode,
  parseChatStreamPayload,
  type TraceNode,
} from '@/utils/traceTimeline'
import { createPlanCard, type PlanCard } from '@/utils/planCard'
import { revokeAttachmentPreviews, type MessageAttachmentVM } from '@/utils/attachment'
import { createTextChunkBatcher } from '@/utils/textChunkBatcher'
import { presentChatHistory } from '@/utils/chatMessagePresentation'
import { createChatCompletion } from '@/utils/chatCompletion'
import {
  connectChatWindows,
  type ChatWindowUpdate,
  type LiveChatTurn,
  type SharedChatTurn,
} from '@/utils/chatWindowSync'
import { shouldRestoreMostRecentSession } from '@/utils/conversationRestore'
import type {
  ChatMessagePhase,
  ExecutionMode,
  LiveSession,
  PlanEvent,
  PlanResultEvent,
} from '@/types/api'

export interface ChatMessage {
  role: 'user' | 'assistant'
  text: string
  nodes: TraceNode[]
  phase?: ChatMessagePhase
  turnId?: string | null
  /** 后端历史消息标识；传输结束与消息、来源的保存回执分别处理。 */
  messageId?: string | null
  historySaved?: boolean | null
  knowledgeSourcesSaved?: boolean | null
  finishReason?: string | null
  /**
   * 这条助手消息是一次失败的结果（额度用尽、后端异常等）。
   *
   * UI 据此渲染成提示样式而不是正常回答——同样一段文字，看起来像"AI 说的话"
   * 还是"系统告诉你这轮没成"，差别很大。
   */
  failed?: boolean
  /** 执行错误独立于回答保存，避免流式失败覆盖已经生成的内容。 */
  error?: string
  // 本条助手消息内的 Plan Mode 确认卡片（P1-1），Manual/高风险操作待人工确认
  plans?: PlanCard[]
  // 该条消息携带的附件（用户消息才有）；历史消息来自后端，新发送消息由 send() 本地拼装并转移 previewUrl 所有权
  attachments?: MessageAttachmentVM[]
}

/** localId 是前端本地生成的临时 key，用于 v-for/移除定位（上传过程中后端 id 还不存在）；
 * status 驱动 tag 的 loading/失败态展示，失败附件不参与拼接。 */
export interface ChatAttachmentItem {
  localId: string
  id?: string
  name: string
  content: string
  status: 'uploading' | 'success' | 'failed'
  errorMessage?: string
  mimeType?: string
  fileSize?: number
  /** 图片附件本地 objectURL（零后端请求的即时缩略图）；发送时所有权转移给消息对象，移除/放弃时需 revoke。 */
  previewUrl?: string
}

/**
 * 单个会话的全部状态。历史演进：最初是面板级单份 ref（切会话即覆盖丢失）→ 组件内按 sessionId 分组
 * （切菜单靠 keep-alive 保命，但切智能体时组件按 :key 重建仍会全丢）→ 现在提到 Pinia 全局 store，
 * 会话与组件生命周期彻底解耦：切页面、切智能体、组件销毁重建都不影响进行中的会话与 SSE 流。
 */
export interface ChatConversation {
  pendingMessage: PendingWorkspaceMessage | null
  /** 已受理或从服务端打开，允许把会话标识写入地址栏。 */
  addressable: boolean
  following?: LiveChatTurn
  sessionId: string
  messages: ChatMessage[]
  input: string
  attachments: ChatAttachmentItem[]
  streaming: boolean
  interrupting: boolean // 已点终止，等后端真正停下来（协作式中断，不保证立即生效）
  interrupted: boolean // 上一轮是被终止结束的，可以点"继续"续跑挂起的工具调用
  abort: (() => void) | null
  /** 执行模式（会话内记忆，默认 auto），随每条消息一起发给后端。 */
  mode: ExecutionMode
  /** 当前会话待确认的 plan 卡片（planId → 卡片），供全局倒计时定时器统一扫描递减。 */
  pendingPlans: Map<string, PlanCard>
}

/** 某个智能体名下的全部会话 + 当前激活会话。 */
interface AgentChatState {
  conversations: Record<string, ChatConversation>
  activeId: string
  windows?: ReturnType<typeof connectChatWindows>
  /** 新建、主动选择或发送之后，迟到的初始历史和其它窗口不得抢回焦点。 */
  selection: number
}

const PREVIEW_MAX_LENGTH = 40

export function createChatConversation(
  sessionId: string,
  messages: ChatMessage[] = [],
): ChatConversation {
  return {
    pendingMessage: null,
    addressable: false,
    sessionId,
    messages,
    input: '',
    attachments: [],
    streaming: false,
    interrupting: false,
    interrupted: messages.at(-1)?.phase === 'STOPPED',
    abort: null,
    mode: 'auto',
    pendingPlans: new Map(),
  }
}

/**
 * 返回是否需要更新历史列表。异步历史和其它窗口只能补充消息，不能覆盖本窗口的
 * 执行、待核对请求或草稿。只有首次进入且没有主动选择时，才定位到最近受理的任务。
 */
function applyWindowUpdate(agent: AgentChatState, turn: LiveChatTurn, update: ChatWindowUpdate) {
  const { sessionId, clientMessageId } = turn
  let target = agent.conversations[sessionId]
  if (target?.pendingMessage || (target?.streaming && !target.following)) return false
  if (target?.following && target.following.acceptedAtMs > turn.acceptedAtMs) return false

  if (update.kind !== 'snapshot') {
    if (!target?.streaming || target.following?.clientMessageId !== clientMessageId) return false
    const last = target.messages.length - 1
    if (update.kind === 'reply') {
      target.messages[last] = update.reply
      return false
    }
    createChatCompletion(target.messages[last], target).complete()
    return true
  }

  const active = agent.conversations[agent.activeId]
  if (!target) {
    agent.conversations[sessionId] = createChatConversation(sessionId)
    target = agent.conversations[sessionId]
  }
  for (const message of target.messages) revokeAttachmentPreviews(message.attachments ?? [])
  target.messages = update.messages
  target.addressable = true
  target.streaming = update.streaming
  target.following = turn
  target.interrupted = target.messages.at(-1)?.phase === 'STOPPED'
  if (!update.streaming) target.interrupting = false
  if (!agent.selection && !active.input && !active.attachments.length
    && (!active.following || active.following.acceptedAtMs < turn.acceptedAtMs)) {
    agent.activeId = sessionId
  }
  return !update.streaming
}

/**
 * 会话预览文案：取首条有内容的用户消息。文字为空但带了附件（只发附件不写字）时，
 * 回退成附件文件名列表——附件现在挂在结构化的 attachments 字段而不是拼进 text，
 * 不这样兜底的话纯附件消息在侧边栏会显示空白预览。
 */
export function previewOfMessages(messages: ChatMessage[]): string {
  const firstUser = messages.find(
    (m) => m.role === 'user' && (m.text.trim().length > 0 || (m.attachments?.length ?? 0) > 0),
  )
  if (!firstUser) return ''
  const text = firstUser.text.trim()
  if (!text) {
    const names = (firstUser.attachments ?? []).map((a) => a.fileName).join('、')
    return names ? `📎 ${names}` : ''
  }
  return text.length > PREVIEW_MAX_LENGTH ? text.slice(0, PREVIEW_MAX_LENGTH) + '...' : text
}

/**
 * 工作区"对话"面板的会话状态（全局，跨组件生命周期存活）。
 *
 * <p>SSE 回调闭包持有 (agentCode, sessionId) 直接写回 store 里对应会话——组件卸载不影响流的继续接收；
 * 组件只是"当前正在看哪个智能体的哪个会话"的视图。historyVersion 在每轮流结束时自增，
 * 侧边栏 watch 它来刷新已落库列表。</p>
 */
export const useChatConversationsStore = defineStore('chatConversations', {
  state: () => ({
    byAgent: {} as Record<string, AgentChatState>,
    /** 每轮对话流结束自增（按 agentCode），侧边栏 watch 它刷新后端历史列表。 */
    historyVersion: {} as Record<string, number>,
    /** Plan 卡片全局单定时器（设计同 vibeConversations），跨全部智能体全部会话统一扫描递减。 */
    planCountdownTimer: null as ReturnType<typeof setInterval> | null,
  }),
  getters: {
    /** 某智能体当前激活的会话（未初始化时 undefined，组件应先 ensureAgent）。 */
    activeOf:
      (state) =>
      (agentCode: string): ChatConversation | undefined => {
        const agent = state.byAgent[agentCode]
        return agent ? agent.conversations[agent.activeId] : undefined
      },
    /** 供历史侧边栏合并展示的内存会话（只含非空或进行中的，空白新会话不进列表）。 */
    liveSessionsOf:
      (state) =>
      (agentCode: string): LiveSession[] => {
        const agent = state.byAgent[agentCode]
        if (!agent) return []
        return Object.values(agent.conversations)
          .map((c) => ({
            sessionId: c.sessionId,
            preview: previewOfMessages(c.messages),
            messageCount: c.messages.length,
            streaming: c.streaming,
          }))
          .filter((c) => c.messageCount > 0 || c.streaming)
      },
    activeIdOf:
      (state) =>
      (agentCode: string): string =>
        state.byAgent[agentCode]?.activeId ?? '',
  },
  actions: {
    /** 新登录、退出和强制改密立即撤销旧会话内存；先断开归属，再取消连接以拒绝迟到回调。 */
    resetForLogin() {
      for (const agent of Object.values(this.byAgent)) agent.windows?.close()
      const previous = Object.values(this.byAgent).flatMap(agent => Object.values(agent.conversations))
      this.byAgent = {}
      this.historyVersion = {}
      if (this.planCountdownTimer) clearInterval(this.planCountdownTimer)
      this.planCountdownTimer = null
      disposeWorkspaceConversations(previous)
    },

    /** 确保某智能体的状态已初始化（至少有一个空会话作为激活会话），组件挂载时调用。 */
    ensureAgent(agentCode: string) {
      if (this.byAgent[agentCode]) return
      const sid = generateUuid()
      this.byAgent[agentCode] = {
        conversations: { [sid]: createChatConversation(sid) },
        activeId: sid,
        selection: 0,
      }
    },

    /** 仅发送窗口持有 SSE 和重试权。查看窗口只更新消息，保留自己的输入和待发送附件。 */
    connectWindows(agentCode: string, token: string) {
      const agent = this.byAgent[agentCode]
      if (!agent || agent.windows) return
      agent.windows = connectChatWindows(agentCode, token, (turn, update) => {
        if (this.byAgent[agentCode] !== agent) return
        if (applyWindowUpdate(agent, turn, update)) {
          this.historyVersion[agentCode] = (this.historyVersion[agentCode] ?? 0) + 1
        }
      })
    },

    /**
     * 新建会话：不 abort 当前会话（进行中的旧会话留在 store 里后台继续流式，可从历史列表找回）。
     * 若当前激活会话本就是空白且没在跑，直接复用它，避免连点"新建"堆一堆空会话。
     */
    newSession(agentCode: string) {
      this.ensureAgent(agentCode)
      const agent = this.byAgent[agentCode]
      agent.selection++
      const cur = agent.conversations[agent.activeId]
      if (cur && !cur.addressable && cur.messages.length === 0 && !cur.streaming) {
        cur.input = ''
        // 复用空白会话相当于放弃这些待发送附件（不会再被发送），立即 revoke 图片本地 objectURL 防泄漏
        revokeAttachmentPreviews(cur.attachments)
        cur.attachments = []
        return
      }
      const sid = generateUuid()
      agent.conversations[sid] = createChatConversation(sid)
      agent.activeId = sid
    },

    /**
     * 打开会话：store 里已有（进行中或本次加载过的）直接切激活，保留实时增量不回源覆盖；
     * 仅对尚未加载的历史会话回源拉取，等待期间以用户最后一次选择为准。
     */
    async openSession(agentCode: string, targetSessionId: string, automatic = false): Promise<void> {
      this.ensureAgent(agentCode)
      const agent = this.byAgent[agentCode]
      if (automatic && agent.selection) return
      const selection = automatic ? agent.selection : ++agent.selection
      if (agent.conversations[targetSessionId]) {
        agent.activeId = targetSessionId
        return
      }
      const history = await getChatSessionMessages(agentCode, targetSessionId)
      if (this.byAgent[agentCode] !== agent || agent.selection !== selection) return
      if (automatic && !shouldRestoreMostRecentSession(this.activeOf(agentCode), targetSessionId, undefined)) return
      // 等待历史期间可能已收到了原窗口的实时消息，旧快照不得覆盖它。
      if (!agent.conversations[targetSessionId]) {
        const conv = createChatConversation(targetSessionId, presentChatHistory(history))
        conv.addressable = true
        agent.conversations[targetSessionId] = conv
      }
      agent.activeId = targetSessionId
    },

    /** 回执丢失时先查库；仅明确未受理时重试冻结的原请求。 */
    async reconcileMessage(agentCode: string) {
      const conv = this.activeOf(agentCode)
      if (!conv?.pendingMessage) return
      await reconcileWorkspaceMessage(conv,
        id => getChatReceipt(agentCode, conv.sessionId, id),
        () => this.byAgent[agentCode]?.conversations[conv.sessionId] === conv,
        () => getChatSessionMessages(agentCode, conv.sessionId))
      if (!conv.pendingMessage) conv.addressable = true
    },

    /**
     * 发送当前激活会话的输入。SSE 回调按 (agentCode, sessionId) 写回 store 对应会话——用户切走、
     * 组件销毁都不影响；onScroll 由组件传入，仅当该会话仍是激活会话时组件才滚动视图。
     */
    send(
      agentCode: string,
      buildMessage: (conv: ChatConversation, text: string) => string,
      onScroll?: () => void,
    ) {
      const agent = this.byAgent[agentCode]
      const conv = agent?.conversations[agent.activeId]
      if (!conv || conv.pendingMessage) return
      const text = conv.input.trim()
      // 输入框内容自动去首尾空白：纯空白输入被拦下时框里的空格也一并清掉，避免"有空格但发不出去"的困惑
      conv.input = text
      const successfulAttachments = conv.attachments.filter((a) => a.status === 'success' && a.id)
      // 有解析成功的附件时允许"只发附件不写文字"（正文即附件内容，满足后端 message 非空要求）
      if (
        (!text && successfulAttachments.length === 0) ||
        conv.streaming ||
        conv.attachments.some((a) => a.status === 'uploading')
      )
        return
      agent.selection++
      conv.following = undefined
      conv.interrupted = false
      const messageToSend = buildMessage(conv, text)
      const attachmentIds =
        successfulAttachments.length > 0
          ? successfulAttachments.map((a) => a.id as string)
          : undefined
      conv.pendingMessage = prepareWorkspaceMessage(conv, {
        sessionId: conv.sessionId, message: messageToSend, rawInput: text,
        mode: conv.mode, attachmentIds
      })
      const pending = conv.pendingMessage
      // 用户气泡展示原始输入 + 独立的附件区（图片缩略图/文件芯片），不把拼进正文的附件全文也显示出来
      // （那部分只是发给模型看的）。受理确认前保留编辑区附件；消息气泡继续使用同一预览。
      conv.messages.push({
        role: 'user',
        text,
        nodes: [],
        attachments:
          successfulAttachments.length > 0
            ? successfulAttachments.map((a) => ({
                id: a.id as string,
                fileName: a.name,
                mimeType: a.mimeType ?? '',
                fileSize: a.fileSize ?? 0,
                parseStatus: 'SUCCESS',
                previewUrl: a.previewUrl,
              }))
            : undefined,
      })
      conv.messages.push({ role: 'assistant', text: '', nodes: [] })
      // 坑：不能拿 push 前创建的原始对象引用去改——响应式数组对存进去的对象是"读取时才转代理"，
      // 改原始对象绕过代理 setter，视图不会增量刷新。push 完再从数组里取，拿到的才是代理本身。
      const assistantMessage = conv.messages[conv.messages.length - 1]
      const start = () => {
        conv.streaming = true
        const sid = conv.sessionId
        const isCurrent = () => this.byAgent[agentCode]?.conversations[sid] === conv
        const isActive = () => isCurrent() && this.byAgent[agentCode]?.activeId === sid
        const textBatcher = createTextChunkBatcher((chunk) => {
          if (!isCurrent()) return
          assistantMessage.text += chunk
          if (isActive()) onScroll?.()
        })

        const completion = createChatCompletion(assistantMessage, conv)
        let sharing: SharedChatTurn | undefined
        const abortStream = streamChat(
          agentCode,
          pending.request,
          {
            onEvent: (event) => {
              const c = this.byAgent[agentCode]?.conversations[sid]
              if (!c || !isCurrent()) return
              if (event.event === 'accepted') {
                if (confirmWorkspaceMessage(conv, pending, event.data)) {
                  conv.addressable = true
                  sharing = agent.windows?.publish({
                    sessionId: sid, clientMessageId: pending.request.clientMessageId,
                  }, () => {
                    textBatcher.flush()
                    return conv.messages
                  })
                }
                return
              }
              sharing?.changed()
              if (event.event !== 'done') pending.sawExecution = true
              if (event.event === 'terminal') {
                textBatcher.flush()
                completion.terminal(event.data)
                return
              }
              if (event.event === 'done') {
                textBatcher.flush()
                return
              }
              if (event.event === 'plan') {
                textBatcher.flush()
                this.applyPlanEvent(c, assistantMessage, event.data)
                if (isActive()) onScroll?.()
                return
              }
              if (event.event === 'plan_result') {
                textBatcher.flush()
                try {
                  const parsed = JSON.parse(event.data) as PlanResultEvent
                  const card = c.pendingPlans.get(parsed.planId)
                  if (card) {
                    card.status = parsed.status
                    card.submitting = false
                    c.pendingPlans.delete(parsed.planId)
                  }
                } catch {
                  /* 静默丢弃 */
                }
                return
              }
              if (event.event.startsWith('node:')) {
                textBatcher.flush()
                const kind = event.event.slice('node:'.length)
                const payload = parseChatStreamPayload(event.data)
                appendChatStreamNode(
                  assistantMessage.nodes,
                  kind,
                  payload.text,
                  payload.source,
                  payload.subagentName,
                )
              } else if (event.event === 'message') {
                const payload = parseChatStreamPayload(event.data)
                if (payload.source) {
                  // 带 source 的正文增量是子Agent 内部产出，复用 ANSWER kind 挂进对应嵌套面板
                  appendChatStreamNode(
                    assistantMessage.nodes,
                    ANSWER_KIND,
                    payload.text,
                    payload.source,
                    payload.subagentName,
                  )
                } else {
                  textBatcher.append(payload.text)
                  return
                }
              }
              // 其余未知事件静默忽略：后端新增 SSE 事件类型时旧前端不受影响（需求 §5.5 向后兼容）
              if (isActive()) onScroll?.()
            },
            onError: (error) => {
              if (!isCurrent()) return
              textBatcher.flush()
              completion.fail(error)
              sharing?.finish()
            },
            onComplete: () => {
              if (!isCurrent()) return
              textBatcher.flush()
              completion.complete()
              sharing?.finish()
              this.historyVersion[agentCode] = (this.historyVersion[agentCode] ?? 0) + 1
            },
          },
        )
        conv.abort = () => {
          textBatcher.flush()
          abortStream()
        }
      }
      pending.retry = start
      start()
      onScroll?.()
    },

    /** 点击"终止"：只通知后端安全中断（协作式），不 abort 前端连接——让 onComplete/onError 在
     * 后端真正停止、SSE 自然结束时收尾，避免界面"已停止"但后端还在跑的假象。 */
    async interrupt(agentCode: string) {
      const agent = this.byAgent[agentCode]
      const conv = agent?.conversations[agent.activeId]
      if (!conv) return
      conv.interrupting = true
      try {
        await interruptChat(agentCode, conv.sessionId)
      } catch (error) {
        conv.interrupting = false
        ElMessage.error('终止失败：' + (error instanceof Error ? error.message : String(error)))
      }
    },

    /** plan 事件（P1-1 HITL）：追加待确认卡片并确保全局倒计时在跑。设计同 vibeConversations。 */
    applyPlanEvent(conv: ChatConversation, assistantMessage: ChatMessage, raw: string) {
      try {
        const parsed = JSON.parse(raw) as PlanEvent
        const card = createPlanCard(parsed)
        const plans = (assistantMessage.plans ??= [])
        plans.push(card)
        // 存响应式代理引用（push 后再取），否则定时器/plan_result 改原始对象视图不更新
        conv.pendingPlans.set(card.planId, plans[plans.length - 1])
        this.ensurePlanCountdown()
      } catch {
        /* 静默丢弃 */
      }
    },

    /** 全局单定时器：每秒扫全部智能体全部会话的待确认卡片递减，归零本地标记超时；无剩余时自停。 */
    ensurePlanCountdown() {
      if (this.planCountdownTimer) return
      this.planCountdownTimer = setInterval(() => {
        let anyPending = false
        for (const agent of Object.values(this.byAgent)) {
          for (const conv of Object.values(agent.conversations)) {
            for (const card of conv.pendingPlans.values()) {
              anyPending = true
              card.remainingSeconds -= 1
              if (card.remainingSeconds <= 0) {
                // 本地倒计时归零：先行标记超时（服务端也会补发 plan_result=TIMEOUT，二者幂等）
                card.status = 'TIMEOUT'
                card.remainingSeconds = 0
                conv.pendingPlans.delete(card.planId)
              }
            }
          }
        }
        if (!anyPending && this.planCountdownTimer) {
          clearInterval(this.planCountdownTimer)
          this.planCountdownTimer = null
        }
      }, 1000)
    },
  },
})
