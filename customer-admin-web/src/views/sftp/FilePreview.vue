<script setup lang="ts">
import { computed, defineAsyncComponent, onMounted, onScopeDispose, ref } from 'vue'
import MarkdownIt from 'markdown-it'
import { sftp, type Connection, type Preview, type Version } from '@/api/sftp'
import { getRequestErrorMessage } from '@/api/request'
import { useAuthSubmissionScope } from '@/composables/useAuthSubmissionScope'
import { formatJson, formatXml } from './formatted'
import DataGrid from './DataGrid.vue'
import { bytes, can, extension, pathName, timestamp } from './files'
import { singleDownload } from './downloads'
import type { Job } from './transfers'

const TextEditor = defineAsyncComponent(() => import('./TextEditor.vue'))
const props = defineProps<{ connection: Connection; path: string; create: boolean }>()
const emit = defineEmits<{ changed: []; queue: [jobs: Job[]]; close: [] }>()
const alive = useAuthSubmissionScope()()
const address = { connectionId: props.connection.id, path: props.path }
const filename = pathName(props.path)
const ext = extension(filename)
const structured = ['csv', 'dat', 'tsv'].includes(ext)
const md = new MarkdownIt({ html: false }).disable(['image', 'link', 'autolink'])
const data = ref<Preview>()
const text = ref('')
const editing = ref(props.create)
const grid = ref(structured && !props.create)
const markdown = ref(false)
const formatted = ref('')
function format() {
  error.value = ''
  try {
    formatted.value = formatted.value ? '' : ext === 'json' ? formatJson(text.value) : formatXml(text.value)
  } catch (e) {
    error.value = getRequestErrorMessage(e, '格式化失败')
  }
}
const remark = ref('')
const wordWrap = ref(false)
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const history = ref(false)
const versions = ref<Version[]>([])
const current = ref<Version>()
const selected = ref<Version[]>([])
const diff = ref<{ left: string; right: string; label: string }>()
const media = ref('')
const zoom = ref(100)
const row = ref(0)
const sheet = ref(0)
const offsets = ref<number[]>([])
const jump = ref(0)
const charset = ref('')
const controller = new AbortController()
const signal = controller.signal
const dirty = computed(() => editing.value && (data.value?.revision === 'NEW' || data.value?.text !== text.value))
const segmented = computed(() => data.value?.kind === 'text' && !!(data.value.more || data.value.offset))
const allowedEdit = computed(() => can(props.connection, 'EDIT'))
const allowedDownload = computed(() => can(props.connection, 'DOWNLOAD'))
const busy = computed(() => loading.value || saving.value)
const full = ref(false)

function release() {
  if (media.value) URL.revokeObjectURL(media.value)
  media.value = ''
}
onScopeDispose(() => {
  controller.abort()
  release()
})
function apply(result: Preview, version?: Version) {
  release()
  current.value = version
  data.value = result
  text.value = result.text
  jump.value = result.offset
  formatted.value = ''
  charset.value = result.charset
  editing.value = false
  history.value = false
  diff.value = undefined
  remark.value = ''
}
async function read(
  version?: Version,
  newSheet = 0,
  newRow = 0,
  pages: number[] = [],
  encoding?: string,
  seek?: number,
) {
  if (busy.value) return
  error.value = ''
  loading.value = true
  try {
    const params = { ...address, versionId: version?.id }
    const result = await sftp.preview(
      {
        ...params,
        sheet: newSheet,
        row: newRow,
        offset: seek ?? pages.at(-1) ?? 0,
        seek: seek !== undefined || undefined,
        charset: encoding,
      },
      signal,
    )
    const blob = ['image', 'pdf'].includes(result.kind) ? await sftp.media(params, signal) : undefined
    if (!alive()) return
    if (seek !== undefined && result.offset && result.offset !== pages.at(-1)) pages = [...pages, result.offset]
    apply(result, version)
    sheet.value = newSheet
    row.value = newRow
    offsets.value = result.offset ? pages : []
    if (blob) media.value = URL.createObjectURL(blob)
  } catch (e) {
    error.value = getRequestErrorMessage(e, '预览失败')
  } finally {
    loading.value = false
  }
}

async function save(version?: Version) {
  if (busy.value || (!version && !dirty.value)) return
  saving.value = true
  error.value = ''
  try {
    if (version && !(await confirmAction('将远端文件恢复到 V' + version.versionNo + '，并生成新版本？'))) return
    const original = data.value
    const segment =
      !version && segmented.value && original
        ? {
            offset: original.offset,
            nextOffset: original.nextOffset,
            expectedSize: original.size,
            expectedModifiedAt: original.modifiedAt,
          }
        : undefined
    if (
      segment &&
      !(await confirmAction('仅替换当前显示的内容，服务端将完整备份和重写文件，耗时可能较长。确认保存本段？'))
    )
      return
    if (!alive()) return
    const result = version
      ? await sftp.restore({ ...address, versionId: version.id, remark: '' })
      : await sftp.save({
          ...address,
          ...segment,
          text: text.value,
          charset: charset.value,
          revision: data.value!.revision,
          remark: remark.value,
        })
    if (!alive()) return
    apply(result)
    if (!segment || !result.offset) offsets.value = []
    sheet.value = row.value = 0
    emit('changed')
    ElMessage.success('已保存并重新读取远端文件')
    if (result.kind === 'image' || result.kind === 'pdf') {
      const blob = await sftp.media(address, signal)
      if (alive()) media.value = URL.createObjectURL(blob)
    }
  } catch (e) {
    error.value = getRequestErrorMessage(e, '保存失败')
  } finally {
    saving.value = false
  }
}

async function showHistory() {
  history.value = true
  diff.value = undefined
  error.value = ''
  selected.value = []
  loading.value = true
  try {
    versions.value = await sftp.versions(address)
  } catch (e) {
    error.value = getRequestErrorMessage(e, '查询版本失败')
  } finally {
    loading.value = false
  }
}
async function compare() {
  loading.value = true
  error.value = ''
  try {
    const [a, b] = [...selected.value].sort((left, right) => left.versionNo - right.versionNo)
    const [left, right] = await Promise.all(
      [a!, b!].map((v) => sftp.preview({ ...address, versionId: v.id }, signal)),
    )
    if (!left || !right || left.kind !== 'text' || right.kind !== 'text' || left.more || right.more) {
      throw new Error('仅支持对比不超过 2 MiB 的文本版本')
    }
    diff.value = { left: left.text, right: right.text, label: 'V' + a!.versionNo + ' → V' + b!.versionNo }
  } catch (e) {
    error.value = getRequestErrorMessage(e, '版本比较失败')
  } finally {
    loading.value = false
  }
}
async function queueDownload(v?: Version) {
  try {
    const job = await singleDownload(
      { ...address, versionId: v?.id },
      (v ? 'V' + v.versionNo + '-' : '') + filename,
      v?.sizeBytes ?? data.value!.size,
      v ? undefined : data.value!.modifiedAt,
    )
    if (!alive()) return
    emit('queue', [job])
    ElMessage.success('已加入下载队列')
  } catch (e) {
    if (!(e instanceof DOMException && e.name === 'AbortError'))
      error.value = getRequestErrorMessage(e, '选择保存位置失败')
  }
}
function confirmAction(message: string) {
  return ElMessageBox.confirm(message, '确认操作', {
    type: 'warning',
    confirmButtonText: '确认',
    cancelButtonText: '取消',
  }).then(
    () => true,
    () => false,
  )
}
async function close() {
  if (saving.value || (dirty.value && !(await confirmAction('关闭后将丢弃未保存的内容，确定关闭？')))) return
  emit('close')
}
function discard() {
  if (!data.value) return
  text.value = data.value.text
  editing.value = false
  error.value = ''
  remark.value = ''
}
function edit() {
  formatted.value = ''
  editing.value = true
  grid.value = markdown.value = false
}
onMounted(() => {
  if (!props.create) return void read()
  data.value = {
    kind: 'text',
    text: '',
    revision: 'NEW',
    size: 0,
    editable: true,
    charset: 'UTF-8',
    more: false,
    modifiedAt: 0,
    offset: 0,
    nextOffset: 0,
    rows: [],
    sheets: [],
  }
  charset.value = 'UTF-8'
})
defineExpose({ dirty, saving })
</script>

<template>
  <el-dialog
    :model-value="true"
    :title="connection.name + ' · ' + path"
    width="92vw"
    top="4vh"
    :fullscreen="full"
    :close-on-click-modal="false"
    :before-close="close"
    append-to-body
  >
    <div class="preview" :class="{ full }">
      <div class="bar">
        <el-button :disabled="busy || editing" @click="read()">远端当前文件</el-button>
        <el-button :disabled="busy || editing" @click="showHistory">历史版本</el-button>
        <template v-if="data && !history">
          <strong v-if="current">V{{ current.versionNo }}</strong>
          <span>{{ bytes(data.size) }}</span>
          <el-button
            v-if="allowedDownload && data.revision !== 'NEW'"
            :disabled="busy"
            icon="Download"
            @click="queueDownload(current)"
            >下载</el-button
          >
          <el-button
            v-if="data.editable && !editing && allowedEdit && !current"
            type="primary"
            icon="Edit"
            :disabled="busy"
            @click="edit"
            >{{ segmented ? '编辑本段' : '在线编辑' }}</el-button
          >
        </template>
        <el-button class="stretch" text :icon="full ? 'ScaleToOriginal' : 'FullScreen'" @click="full = !full">{{
          full ? '退出全屏' : '全屏'
        }}</el-button>
      </div>
      <el-alert v-if="error" :title="error" type="error" :closable="false" />
      <div v-if="busy" class="hint">{{ saving ? '保存中…' : '正在读取…' }}</div>
      <template v-if="history">
        <div class="bar">
          <template v-if="diff"><el-button @click="showHistory">返回版本列表</el-button> {{ diff.label }}</template>
          <el-button v-else :disabled="busy || selected.length !== 2" @click="compare">对比选中的两个版本</el-button>
        </div>
        <div class="surface">
          <TextEditor
            v-if="diff"
            :name="filename"
            :model-value="diff.right"
            :original="diff.left"
            readonly
            :wrap="false"
          />
          <el-table
            v-else
            :data="versions"
            height="100%"
            @selection-change="(items: Version[]) => (selected = items)"
          >
            <el-table-column type="selection" width="40" />
            <el-table-column label="版本" width="120"
              ><template #default="{ row: r }"
                >V{{ r.versionNo }}
                <el-tag v-if="r.publishStatus === 'UNCERTAIN'" type="warning">待核对</el-tag></template
              ></el-table-column
            >
            <el-table-column label="修改人" prop="username" min-width="120" />
            <el-table-column label="修改时间" width="170"
              ><template #default="{ row: r }">{{ timestamp(r.createdAt) }}</template></el-table-column
            >
            <el-table-column label="大小" width="110"
              ><template #default="{ row: r }">{{ bytes(r.sizeBytes) }}</template></el-table-column
            >
            <el-table-column label="说明" prop="remark" min-width="160" />
            <el-table-column label="操作" width="180" fixed="right">
              <template #default="{ row: r }">
                <el-button link type="primary" :disabled="busy" @click="read(r)">查看</el-button>
                <el-button v-if="allowedDownload" link :disabled="busy" @click="queueDownload(r)">下载</el-button>
                <el-button v-if="allowedEdit" link type="warning" :disabled="busy" @click="save(r)">恢复</el-button>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </template>
      <template v-else-if="data">
        <div class="bar" v-if="data.kind === 'text'">
          <el-select
            :model-value="charset"
            style="width: 125px"
            :disabled="busy || (editing && data.revision !== 'NEW')"
            @change="(cs: string) => (data?.revision === 'NEW' ? (charset = cs) : read(current, 0, 0, [], cs))"
          >
            <el-option v-for="cs in ['UTF-8', 'GBK', 'GB18030']" :key="cs" :value="cs" />
          </el-select>
          <el-button v-if="structured && !editing" @click="grid = !grid">{{ grid ? '原始文本' : '表格' }}</el-button>
          <el-button v-if="ext === 'md' && !editing" @click="markdown = !markdown">{{
            markdown ? '原始文本' : '渲染预览'
          }}</el-button>
          <el-button v-if="['json', 'xml'].includes(ext) && !editing && !data.more && !data.offset" @click="format">{{
            formatted ? '原始文本' : '格式化预览'
          }}</el-button>
          <el-checkbox v-if="!grid && !markdown" v-model="wordWrap">自动换行</el-checkbox>
          <template v-if="!editing && segmented">
            <el-button :disabled="busy || !data.offset" @click="read(current, 0, 0, [], charset)">首段</el-button>
            <el-button :disabled="busy || !offsets.length" @click="read(current, 0, 0, offsets.slice(0, -1), charset)"
              >返回上段</el-button
            >
            <span :title="data.offset + ' – ' + data.nextOffset + ' 字节'"
              >{{ bytes(data.offset) }} – {{ bytes(data.nextOffset) }}</span
            >
            <el-button
              :disabled="busy || !data.more"
              @click="read(current, 0, 0, [...offsets, data.nextOffset], charset)"
              >下一段</el-button
            >
            <el-button :disabled="busy || !data.more" @click="read(current, 0, 0, offsets, charset, data.size)"
              >末段</el-button
            >
            <el-input-number
              v-model="jump"
              aria-label="字节偏移"
              :controls="false"
              :min="0"
              :max="data.size"
              :precision="0"
              style="width: 118px"
            />
            <el-button :disabled="busy || jump == null" @click="read(current, 0, 0, offsets, charset, jump)"
              >按字节跳转</el-button
            >
          </template>
          <template v-if="editing">
            <span v-if="segmented">仅编辑 {{ data.offset }} 至 {{ data.nextOffset - 1 }} 字节</span>
            <el-input
              v-model="remark"
              :disabled="saving"
              style="flex: 1; min-width: 130px"
              placeholder="修改说明（可选）"
              maxlength="255"
            />
            <el-button
              v-if="data.revision !== 'NEW'"
              :disabled="saving"
              @click="discard"
              >放弃修改</el-button
            >
            <el-button type="primary" :loading="saving" :disabled="!dirty" @click="save()">保存并生成版本</el-button>
          </template>
        </div>
        <div v-if="data.kind === 'excel'" class="bar">
          <el-select
            :model-value="sheet"
            style="width: 180px"
            :disabled="busy"
            @change="(s: number) => read(current, s)"
          >
            <el-option v-for="(name, i) in data.sheets" :key="name" :label="name" :value="i" />
          </el-select>
          <el-button :disabled="busy || !row" @click="read(current, sheet, row - 200)">前 200 行</el-button>
          <el-button :disabled="busy || !data.more" @click="read(current, sheet, row + 200)">后 200 行</el-button>
          只读 · 从第 {{ row + 1 }} 行开始
        </div>
        <div v-if="data.kind === 'image'" class="bar">
          <el-button @click="zoom = Math.max(20, zoom - 20)">缩小</el-button>{{ zoom }}%<el-button
            @click="zoom = Math.min(300, zoom + 20)"
            >放大</el-button
          >
        </div>
        <div class="surface">
          <img v-if="data.kind === 'image' && media" :src="media" :alt="filename" :style="{ width: zoom + '%' }" />
          <iframe v-else-if="data.kind === 'pdf' && media" :title="filename" :src="media" />
          <DataGrid v-else-if="data.kind === 'excel'" :rows="data.rows" :row="row" />
          <template v-else-if="data.kind === 'text'">
            <DataGrid v-if="grid" :text="text" :row="0" :offset="data.offset" :partial="data.more || !!data.offset" />
            <article v-else-if="markdown" v-html="md.render(text)" />
            <TextEditor v-else-if="formatted" :name="filename" :model-value="formatted" readonly :wrap="wordWrap" />
            <TextEditor
              v-else
              :key="data.revision + '-' + data.offset"
              v-model="text"
              :name="filename"
              :readonly="!editing || saving"
              :wrap="wordWrap"
              @save="save()"
            />
          </template>
          <el-empty v-else description="此文件为二进制或超出预览限制，请下载查看" />
        </div>
      </template>
    </div>
  </el-dialog>
</template>

<style scoped>
.preview {
  display: flex;
  flex-direction: column;
  gap: 10px;
  height: calc(90dvh - 90px);
  min-height: 340px;
}
.full {
  height: calc(100dvh - 84px);
}
.surface {
  flex: 1;
  min-height: 0;
  overflow: auto;
  border-top: 1px solid var(--cw-line);
}
.bar {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.bar .el-button + .el-button {
  margin-left: 0;
}
.bar .stretch {
  margin-left: auto !important;
}
iframe {
  border: 0;
  width: 100%;
  height: 100%;
}
article {
  padding: 10px;
  overflow-wrap: anywhere;
}
.hint {
  font-size: 13px;
  color: var(--cw-cobalt);
}
</style>
