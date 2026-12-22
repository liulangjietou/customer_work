<script setup lang="ts">
import { watch } from 'vue'
import { getTicketExecution } from '@/api/user-ticket'
import CrudLoadState from '@/components/CrudLoadState.vue'
import { useQueryState } from '@/composables/useQueryState'
import type { TicketExecutionView } from '@/types/ticket'

const props = defineProps<{ ticketId: string }>()

const STAGE_LABELS: Record<string, string> = {
  GREETING: '接待识别',
  COLLECTING: '收集信息',
  PROCESSING: '业务处理',
  CONFIRMING: '确认收尾',
  ESCALATED: '已转人工',
}
const STEP_LABELS: Record<string, string> = {
  'tool-call': '调用工具',
  'final-answer': '给出答复',
  error: '处理出错',
  'agent-tool-call-repeated': '重复调用同一工具',
  'agent-iters-exhausted': '处理次数用尽',
  'self-correction-unverified-claim': '拦下未核实的承诺',
  'sensitive-inbound-fail-closed': '敏感词检查不可用，已拦截提问',
  'sensitive-inbound-block': '提问含敏感词，已拦截',
  'sensitive-inbound-mask': '提问含敏感词，已遮盖',
  'sensitive-inbound-review': '提问含敏感词，待复核',
  'sensitive-outbound-block': '答复含敏感词，已拦截',
  'sensitive-outbound-mask': '答复含敏感词，已遮盖',
  'sensitive-outbound-review': '答复含敏感词，待复核',
}

const { data, loading, error, load, reset } = useQueryState<TicketExecutionView | null>(
  () => getTicketExecution(props.ticketId),
  () => null,
)
watch(() => props.ticketId, reset, { flush: 'sync' })

function formatTime(ms: number) {
  return new Date(ms).toLocaleString('zh-CN', { hour12: false })
}
</script>

<template>
  <section class="ticket-execution" aria-label="智能体处理过程">
    <div class="heading">
      <h3>智能体处理过程</h3>
      <el-button text :loading="loading" @click="load">{{ data ? '刷新过程' : '查看过程' }}</el-button>
    </div>
    <CrudLoadState :error="error" :has-stale-data="!!data" :loading="loading" @retry="load" />
    <template v-if="data">
      <p v-if="data.dialogStage">
        当前阶段：{{ STAGE_LABELS[data.dialogStage] ?? data.dialogStage }}
      </p>
      <p v-if="!data.complete" role="status">部分信息读取失败，以下内容可能不完整。</p>
      <p v-if="!data.recorded">系统没有开启处理过程记录，无法查看具体步骤。</p>
      <p v-else-if="!data.steps.length">这个会话还没有智能体处理记录。</p>
      <ol v-else>
        <li v-for="(step, index) in data.steps" :key="index">
          <time>{{ formatTime(step.createdAtMs) }}</time>
          <span
            >{{ STEP_LABELS[step.type] ?? step.type
            }}<template v-if="step.tool">：{{ step.tool }}</template></span
          >
        </li>
      </ol>
    </template>
  </section>
</template>

<style scoped>
.ticket-execution {
  padding: 16px;
  border-bottom: 1px solid var(--cw-line);
}
.heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}
h3 {
  margin: 0;
  font-size: 15px;
}
p {
  margin: 8px 0 0;
  color: var(--cw-text-muted);
  font-size: 12px;
  line-height: 1.7;
}
ol {
  max-height: 260px;
  overflow-y: auto;
  list-style: none;
  padding: 0;
  margin: 10px 0 0;
}
li {
  padding: 8px 0;
  border-top: 1px solid var(--cw-line);
  font-size: 13px;
  overflow-wrap: anywhere;
}
time {
  display: block;
  color: var(--cw-text-muted);
  font-size: 12px;
}
@media (max-width: 680px) {
  .ticket-execution :deep(.el-button) {
    min-height: 44px;
  }
}
</style>
