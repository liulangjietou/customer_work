<script setup lang="ts">
import { computed, ref, onScopeDispose, watch } from 'vue'
import { type Connection, type Conflict, type Entry, type Address } from '@/api/sftp'
import { getRequestErrorMessage } from '@/api/request'
import { join, can, bytes, folderPath, validName } from './files'
import { children, mkdir, transfer, uploads, type Job } from './transfers'

const props = defineProps<{
  source: Address
  target?: Address
  entries: Entry[]
  files?: File[]
  kind: 'sync' | 'copy' | 'move' | 'upload'
  connections: Connection[]
}>()
const emit = defineEmits<{ close: []; queue: [jobs: Job[]] }>()
const title = { sync: '目录对比与同步', copy: '复制到', move: '移动到', upload: '上传文件' }[props.kind]
const sync = props.kind === 'sync'
const dest = ref({ ...(props.target || props.source) })
const target = computed(() => props.connections.find((c) => c.id === dest.value.connectionId)!)
const eligible = computed(() => props.connections.filter((c) => can(c, 'UPLOAD')))
const policy = ref<Conflict>(sync ? 'skip' : 'rename')
const error = ref('')
const scanning = ref(false)
const controller = new AbortController()
onScopeDispose(() => controller.abort())
type Difference = { relative: string; reason: string; entry?: Entry }
const changes = ref<Difference[]>()
const selected = ref<Difference[]>([])
const scan = new Map<string, Entry>()

watch(
  () => [dest.value.path, dest.value.connectionId],
  () => {
    changes.value = undefined
    error.value = ''
    policy.value = 'skip'
  },
)

async function walk(folder: Address, visitor: (name: string, entry: Entry) => void, selected?: Entry[], prefix = '') {
  for await (const entry of selected || children(folder, controller.signal)) {
    const relative = prefix + entry.name
    visitor(relative, entry)
    if (entry.directory) await walk({ ...folder, path: entry.path }, visitor, undefined, relative + '/')
  }
}

function check() {
  const { connectionId } = dest.value
  const path = folderPath(dest.value.path)
  if (props.files?.some((file) => !(file.webkitRelativePath || file.name).split('/').every(validName))) {
    throw new Error('上传路径含有通配符、反斜杠或保留名称')
  }
  if (props.files?.some((file) => file.size > 1024 ** 3)) throw new Error('单文件上传上限为 1 GiB')
  if (connectionId !== props.source.connectionId) return
  const nested = (a: string, b: string) => join(a, '').startsWith(join(b, ''))
  if (sync && (nested(path, props.source.path) || nested(props.source.path, path)))
    throw new Error('同一连接不能同步相同或嵌套的目录')
  if (!sync && props.entries.some((entry) => entry.directory && nested(path, entry.path)))
    throw new Error('不能把目录传输到自身或子目录')
  if (path === props.source.path && !props.files && (props.kind === 'move' || policy.value !== 'rename'))
    throw new Error('请选择其他目标目录')
}
watch(policy, (value) => {
  if (sync && value === 'skip') selected.value = selected.value.filter((item) => item.reason === '源端新增')
})
async function compare() {
  scanning.value = true
  error.value = ''
  try {
    check()
    scan.clear()
    const result: Difference[] = []
    await walk({ ...dest.value, path: folderPath(dest.value.path) }, (key, entry) => scan.set(key, entry))
    await walk(props.source, (relative, entry) => {
      const other = scan.get(relative)
      scan.delete(relative)
      if (!other) result.push({ relative, entry, reason: '源端新增' })
      else if (entry.directory !== other.directory) throw new Error('文件与目录同名，请先处理 ' + relative)
      else if (!entry.directory && (other.size !== entry.size || entry.modifiedAt !== other.modifiedAt)) {
        result.push({ relative, entry, reason: entry.modifiedAt < other.modifiedAt ? '目标更新' : '内容可能不同' })
      }
    })
    for (const relative of scan.keys()) result.push({ relative, reason: '仅目标端（保留）' })
    changes.value = result
    selected.value = result.filter((item) => item.reason === '源端新增')
  } catch (e) {
    error.value = getRequestErrorMessage(e, '读取目录失败')
  } finally {
    scanning.value = false
  }
}

async function start() {
  if (scanning.value) return
  scanning.value = true
  error.value = ''
  try {
    check()
    const destination = { ...dest.value, path: folderPath(dest.value.path) }
    const jobs: Job[] = []
    const schedule = (relative: string, entry: Entry) => {
      const path = join(destination.path, relative)
      if (entry.directory) {
        if (!can(target.value, 'EDIT')) throw new Error('目标连接需要编辑权限以创建目录')
        jobs.push(mkdir({ ...destination, path }))
      } else
        jobs.push(
          transfer(
            {
              ...props.source,
              path: entry.path,
              targetConnectionId: destination.connectionId,
              target: path,
              conflict: policy.value,
              move: props.kind === 'move',
            },
            entry.size,
          ),
        )
    }
    if (props.files) jobs.push(...uploads(destination, props.files, policy.value))
    else if (sync) {
      const selectedItems = new Set(selected.value)
      for (const item of changes.value || []) {
        if (!item.entry) continue
        if (
          selectedItems.has(item) ||
          (item.entry.directory && selected.value.some((other) => other.relative.startsWith(item.relative + '/')))
        ) {
          schedule(item.relative, item.entry)
        }
      }
    } else await walk(props.source, schedule, props.entries)
    if (!controller.signal.aborted) emit('queue', jobs)
  } catch (e) {
    error.value = getRequestErrorMessage(e, '创建任务失败')
  } finally {
    scanning.value = false
  }
}
</script>
<template>
  <el-dialog :model-value="true" :title="title" width="620px" @close="emit('close')">
    <p v-if="files">{{ files.length }} 个文件，共 {{ bytes(files.reduce((sum, f) => sum + f.size, 0)) }}</p>
    <p v-else>
      从 {{ connections.find((c) => c.id === source.connectionId)?.name }} · {{ source.path }}
      {{ sync ? '（含子目录和隐藏文件）' : '中的 ' + entries.length + ' 项' }}
    </p>
    <el-form label-width="80px" :disabled="scanning" @submit.prevent>
      <el-form-item label="目标连接">
        <el-select v-model="dest.connectionId" :disabled="!!files" @change="dest.path = '/'">
          <el-option v-for="item in eligible" :key="item.id" :label="item.name" :value="item.id" />
        </el-select>
      </el-form-item>
      <el-form-item label="目标目录"><el-input v-model="dest.path" :disabled="!!files" /></el-form-item>
      <el-form-item label="同名文件">
        <el-radio-group v-model="policy">
          <el-radio value="skip">跳过</el-radio>
          <el-radio v-if="!sync" value="rename">自动重命名</el-radio>
          <el-radio v-if="kind !== 'move'" value="overwrite" :disabled="!target || !can(target, 'EDIT')"
            >覆盖并存版本</el-radio
          >
        </el-radio-group>
      </el-form-item>
    </el-form>
    <p v-if="kind === 'move'">文件移动成功后会从源端删除，源端目录结构保留。</p>
    <template v-if="sync">
      <p>单向同步，按文件大小及修改时间比较。目标端多出的文件保留，同名差异项需选择覆盖。</p>
      <div v-if="changes" class="changes">
        <p v-if="!changes.length">两个目录的文件大小和修改时间一致</p>
        <label v-for="item in changes" :key="item.relative">
          <input
            type="checkbox"
            v-model="selected"
            :value="item"
            :disabled="!item.entry || (item.reason !== '源端新增' && policy !== 'overwrite')"
          />
          <span>{{ item.relative }}</span
          ><small>{{ item.reason }}</small>
        </label>
      </div>
    </template>
    <el-alert v-if="error" type="error" :title="error" :closable="false" />
    <template #footer>
      <el-button @click="emit('close')">取消</el-button>
      <el-button v-if="sync && !changes" type="primary" :loading="scanning" @click="compare">对比目录</el-button>
      <el-button
        v-else
        type="primary"
        :loading="scanning"
        :disabled="!target || !can(target, 'UPLOAD') || (sync && !selected.length)"
        @click="start"
      >
        {{ sync ? '同步选中项' : '开始传输' }}
      </el-button>
    </template>
  </el-dialog>
</template>
<style scoped>
p {
  font-size: 13px;
  color: var(--cw-text-muted);
  overflow-wrap: anywhere;
  margin: 0 0 12px;
}
.changes {
  max-height: 35vh;
  overflow: auto;
}
label {
  display: flex;
  gap: 6px;
  align-items: center;
  padding: 6px;
  border-bottom: 1px solid var(--cw-line);
}
label span {
  flex: 1;
  overflow-wrap: anywhere;
}
</style>
