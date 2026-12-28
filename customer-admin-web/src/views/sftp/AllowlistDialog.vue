<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { getRequestErrorMessage } from '@/api/request'
import { sftp, type Allowlist } from '@/api/sftp'
import { useAuthSubmissionScope } from '@/composables/useAuthSubmissionScope'

const emit = defineEmits<{ close: [] }>()
const alive = useAuthSubmissionScope()()
const snapshot = ref<Allowlist>()
const busy = ref(false)
const enabled = ref(false)
const text = ref('')
const error = ref('')
const hosts = computed(() => [...new Set(text.value.split(/[,\r\n]/).map((s) => s.trim()).filter(Boolean))])
const dirty = computed(() => {
  const saved = snapshot.value
  return !!saved && (enabled.value !== saved.enabled || hosts.value.join('\n') !== saved.hosts.join('\n'))
})
const blocksAll = computed(() => enabled.value && !hosts.value.length)
defineExpose({ pending: computed(() => busy.value || dirty.value) })

function allowDiscard() {
  return !dirty.value || window.confirm('放弃尚未保存的白名单修改？')
}
function close() {
  if (!busy.value && allowDiscard()) emit('close')
}
async function load() {
  if (!busy.value && allowDiscard()) await sync()
}
async function save() {
  if (!snapshot.value || busy.value || !dirty.value) return
  if (blocksAll.value && !window.confirm('名单为空，保存后所有租户都将无法新建内网连接。确定继续？')) return
  await sync({ enabled: enabled.value, hosts: hosts.value, revision: snapshot.value.revision })
}
async function sync(change?: Allowlist) {
  busy.value = true
  error.value = ''
  try {
    const result = change ? await sftp.saveAllowlist(change) : await sftp.allowlist()
    if (!alive()) return
    if (typeof result?.enabled !== 'boolean' || !Array.isArray(result.hosts) || !Number.isSafeInteger(result.revision)) {
      throw new Error('未取得完整配置，请重新加载')
    }
    snapshot.value = result
    text.value = result.hosts.join('\n')
    enabled.value = result.enabled
    if (change) ElMessage.success('白名单已保存，下次连接生效')
  } catch (e) {
    if (alive()) error.value = getRequestErrorMessage(e, change ? '保存失败，请重试' : '读取失败，请重试')
  } finally {
    busy.value = false
  }
}
onMounted(load)
</script>

<template>
  <el-dialog
    :model-value="true"
    title="内网白名单"
    width="min(560px, 94vw)"
    align-center
    append-to-body
    :close-on-click-modal="false"
    :show-close="!busy"
    :before-close="close"
  >
    <div class="settings">
      <p>适用于所有租户的 SFTP 连接。保存后下次连接生效，无需重启服务。</p>
      <el-alert v-if="error" type="error" :closable="false" show-icon>
        {{ error }} <el-button link type="primary" :disabled="busy" @click="load">重新加载</el-button>
      </el-alert>
      <el-skeleton v-if="!snapshot && busy" :rows="4" animated />
      <template v-if="snapshot">
        <div class="policy">
          <div>
            <strong>启用内网白名单校验</strong>
            <p>{{ enabled ? '仅允许连接名单中的内网主机。' : '关闭时保留名单，不校验内网主机是否在名单中。' }}</p>
          </div>
          <el-switch v-model="enabled" :disabled="busy" aria-label="启用内网白名单校验" />
        </div>
        <div>
          <div class="label">
            <strong>允许的内网主机</strong>
            <span>{{ hosts.length }} 个主机</span>
          </div>
          <el-input
            v-model="text"
            type="textarea"
            aria-label="允许的内网主机"
            :rows="5"
            :disabled="busy"
            resize="vertical"
            spellcheck="false"
            placeholder="files.example.test&#10;10.0.0.20"
          />
          <p>填写域名或 IP，每行一个或用英文逗号分隔。无需填写协议、端口和路径。</p>
        </div>
        <el-alert v-if="blocksAll" type="warning" :closable="false" show-icon
          >开启后若名单为空，将禁止所有内网连接。</el-alert
        >
        <p>白名单仅限制内网访问，不影响公网连接和 SSH 主机指纹校验。</p>
      </template>
    </div>
    <template #footer>
      <el-button :disabled="busy" @click="close">{{ dirty ? '取消' : '关闭' }}</el-button>
      <el-button type="primary" :disabled="busy || !dirty" :loading="busy && !!snapshot" @click="save">保存</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.settings {
  display: grid;
  gap: 18px;
  max-height: 65dvh;
  overflow: auto;
  color: var(--cw-text);
}
.settings p,
.label span {
  margin: 0;
  color: var(--cw-text-muted);
  font-size: 13px;
  line-height: 1.65;
}
.policy,
.label {
  display: flex;
  justify-content: space-between;
  align-items: center;
  gap: 12px;
}
.policy {
  background: var(--cw-canvas);
  border-radius: var(--cw-radius-md);
  padding: 14px 16px;
}
.policy p,
.el-textarea + p {
  margin-top: 6px;
}
.label {
  margin-bottom: 8px;
}
</style>
