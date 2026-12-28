<script setup lang="ts">
import { computed, reactive, ref, onMounted, onBeforeUnmount, watch } from 'vue'
import { sftp, type Connection, type Entry, type Query } from '@/api/sftp'
import { getRequestErrorMessage } from '@/api/request'
import { copyText } from '@/views/system/devtools/composables/useCopy'
import { bytes, can, extension, folderPath, join, parent, timestamp } from './files'
import DirectoryTree from './DirectoryTree.vue'
import PaneFilters from './PaneFilters.vue'

const props = defineProps<{
  connection: Connection
  initial: string
  favorite: boolean
  split: boolean
  refresh: number
}>()
const emit = defineEmits<{
  loaded: [path: string]
  path: [path: string]
  open: [entry: Entry]
  bookmark: []
  upload: [files: File[]]
  action: [name: string, entries: Entry[]]
}>()
const query = reactive<Query>({
  path: props.initial,
  connectionId: props.connection.id,
  page: 1,
  pageSize: 100,
  dateMode: props.connection.dateMode,
  sort: 'modifiedAt',
  descending: true,
})
const previous = ref<string[]>([])
const next = ref<string[]>([])
const editing = ref(false)
const address = ref('')
const selected = ref<Entry[]>([])
const entries = ref<Entry[]>([])
const total = ref(0)
const error = ref('')
const loading = ref(false)
const drag = ref(false)
const input = ref<HTMLInputElement>()
const folder = ref<HTMLInputElement>()
const table = ref<{ setScrollTop: (value: number) => void }>()
const context = ref<{ entry: Entry; left: number; top: number }>()
const tree = ref(false)
let request: AbortController | undefined
const allowed = (permission: Parameters<typeof can>[1]) => can(props.connection, permission)
const actions = computed(() => {
  const rows = context.value ? [context.value.entry] : selected.value
  const one = rows.length === 1
  return [
    ['open', one && rows[0]?.directory ? '打开目录' : '打开文件', one],
    ['download', '下载', allowed('DOWNLOAD')],
    ['copy', '复制到…', allowed('DOWNLOAD')],
    ['move', '移动到…', allowed('DOWNLOAD') && allowed('DELETE')],
    ['rename', one ? '重命名' : '批量重命名', allowed('EDIT')],
    ['path', '复制完整路径', one],
    ['chmod', '修改权限', allowed('MANAGE')],
    ['stat', '属性', one],
    ['delete', '删除', allowed('DELETE')],
  ]
    .filter((item) => item[2])
    .map(([value, label]) => ({ value: String(value), label: String(label) }))
})
const crumbs = computed(() =>
  query.path
    .split('/')
    .filter(Boolean)
    .map((name, i, all) => ({
      name,
      path: '/' + all.slice(0, i + 1).join('/'),
    })),
)
async function load(refresh = false) {
  request?.abort()
  request = new AbortController()
  const { signal } = request
  loading.value = true
  error.value = ''
  entries.value = []
  selected.value = []
  closeContext()
  try {
    const result = await sftp.list({ ...query, refresh }, signal)
    if (signal.aborted) return
    entries.value = result.entries
    total.value = result.total
    emit('loaded', query.path)
    table.value?.setScrollTop(0)
  } catch (e) {
    if (!signal.aborted) error.value = getRequestErrorMessage(e, '目录加载失败')
  } finally {
    if (!signal.aborted) loading.value = false
  }
}
function navigate(path: string, direction?: 'before' | 'after') {
  try {
    path = folderPath(path)
  } catch (e) {
    return ElMessage.warning(getRequestErrorMessage(e, '路径无效'))
  }
  editing.value = false
  if (path !== query.path) {
    if (direction === 'before') next.value.push(query.path)
    else previous.value.push(query.path)
    if (!direction) next.value = []
    query.path = path
    query.name = undefined
    query.extension = undefined
    query.minSize = query.maxSize = undefined
    query.from = query.to = undefined
    emit('path', path)
  }
  search()
}
function search() {
  query.page = 1
  void load()
}
function sort({ prop, order }: { prop: Query['sort']; order: string }) {
  query.sort = order ? prop : 'modifiedAt'
  query.descending = order !== 'ascending'
  search()
}
function open(entry: Entry) {
  if (entry.directory) navigate(entry.path)
  else emit('open', entry)
}
function files(list?: FileList | null) {
  drag.value = false
  if (list?.length && allowed('UPLOAD') && !error.value && !loading.value) emit('upload', Array.from(list))
}
function showContext(entry: Entry, _: unknown, event: MouseEvent) {
  event.preventDefault()
  context.value = {
    entry,
    left: Math.max(0, Math.min(window.innerWidth - 154, event.clientX)),
    top: Math.max(0, Math.min(window.innerHeight - 325, event.clientY)),
  }
}
function closeContext() {
  context.value = undefined
}
function command(action: string) {
  const rows = context.value ? [context.value.entry] : [...selected.value]
  closeContext()
  if (!rows.length) return
  if (action === 'open') open(rows[0]!)
  else if (action === 'path') void copyText(join(props.connection.rootPath, rows[0]!.path.slice(1)), '路径')
  else emit('action', action, rows)
}

onMounted(() => {
  void load()
  document.addEventListener('click', closeContext)
})
onBeforeUnmount(() => {
  request?.abort()
  document.removeEventListener('click', closeContext)
})
watch(
  () => props.refresh,
  () => load(true),
)
defineExpose({ navigate })
</script>

<template>
  <section
    class="files"
    :class="{ drag, split }"
    @dragover.prevent="drag = allowed('UPLOAD')"
    @dragleave.self="drag = false"
    @drop.prevent="files($event.dataTransfer?.files)"
  >
    <div class="bar path">
      <el-button
        text
        icon="Back"
        title="后退"
        aria-label="后退"
        :disabled="!previous.length"
        @click="navigate(previous.pop()!, 'before')"
      />
      <el-button
        text
        icon="Right"
        title="前进"
        aria-label="前进"
        :disabled="!next.length"
        @click="navigate(next.pop()!, 'after')"
      />
      <el-button
        text
        icon="Top"
        title="上级目录"
        aria-label="上级目录"
        :disabled="query.path === '/'"
        @click="navigate(parent(query.path))"
      />
      <el-button text icon="Refresh" title="刷新" aria-label="刷新" @click="load(true)" />
      <el-button text icon="FolderOpened" title="浏览目录" aria-label="浏览目录" @click="tree = true" />
      <el-input
        v-if="editing"
        v-model="address"
        aria-label="完整路径"
        autofocus
        @keyup.enter="navigate(address)"
        @keyup.esc="editing = false"
      >
        <template #append><el-button @click="navigate(address)">前往</el-button></template>
      </el-input>
      <div v-else class="crumbs">
        <button @click="navigate('/')">根目录</button>
        <template v-for="item in crumbs" :key="item.path">
          / <button @click="navigate(item.path)">{{ item.name }}</button></template
        >
      </div>
      <el-button
        text
        icon="EditPen"
        title="输入路径"
        aria-label="输入路径"
        @click="() => { address = query.path; editing = !editing }"
      />
      <el-button
        text
        :icon="favorite ? 'StarFilled' : 'Star'"
        :type="favorite ? 'warning' : 'default'"
        title="收藏目录"
        aria-label="收藏目录"
        @click="emit('bookmark')"
      />
    </div>
    <PaneFilters :model-value="query" :template="connection.dateTemplate" @load="search" @navigate="navigate" />
    <div class="bar tools">
      <input
        ref="input"
        hidden
        type="file"
        multiple
        @change="() => { files(input?.files); input!.value = '' }"
      />
      <input
        ref="folder"
        hidden
        type="file"
        webkitdirectory
        @change="() => { files(folder?.files); folder!.value = '' }"
      />
      <el-button
        v-if="allowed('UPLOAD')"
        type="primary"
        icon="Upload"
        :disabled="loading || !!error"
        @click="input?.click()"
        >上传</el-button
      >
      <el-dropdown
        v-if="allowed('EDIT')"
        trigger="click"
        :disabled="loading || !!error"
        @command="(name: string) => (name === 'folder' ? folder?.click() : emit('action', name, []))"
      >
        <el-button icon="Plus">新建</el-button>
        <template #dropdown
          ><el-dropdown-menu>
            <el-dropdown-item command="new">新建文本文件</el-dropdown-item>
            <el-dropdown-item command="mkdir">新建目录</el-dropdown-item>
            <el-dropdown-item v-if="allowed('UPLOAD')" command="folder">上传文件夹</el-dropdown-item>
          </el-dropdown-menu></template
        >
      </el-dropdown>
      <el-button v-if="allowed('DOWNLOAD')" icon="Download" :disabled="!selected.length" @click="command('download')"
        >下载</el-button
      >
      <el-button v-if="split && allowed('DOWNLOAD')" :disabled="!selected.length" @click="command('copy')"
        >复制到另一侧</el-button
      >
      <el-dropdown trigger="click" :disabled="!selected.length" @command="command">
        <el-button :disabled="!selected.length" icon="MoreFilled"
          >更多{{ selected.length ? ' (' + selected.length + ')' : '' }}</el-button
        >
        <template #dropdown
          ><el-dropdown-menu>
            <el-dropdown-item v-for="a in actions" :key="a.value" :command="a.value">{{ a.label }}</el-dropdown-item>
          </el-dropdown-menu></template
        >
      </el-dropdown>
    </div>
    <div class="list" v-loading="loading">
      <el-table
        ref="table"
        :data="entries"
        row-key="path"
        height="100%"
        @selection-change="(rows: Entry[]) => (selected = rows)"
        @row-dblclick="open"
        @row-contextmenu="showContext"
        @sort-change="sort"
      >
        <el-table-column type="selection" width="40" />
        <el-table-column label="名称" prop="name" sortable="custom" :min-width="split ? 145 : 185">
          <template #default="{ row }">
            <button class="file" :title="row.name" @click.stop="open(row)">
              <el-icon :class="row.directory ? 'folder' : 'doc'"
                ><FolderOpened v-if="row.directory" /><Document v-else
              /></el-icon>
              <span>{{ row.name }}</span>
            </button>
          </template>
        </el-table-column>
        <el-table-column label="大小" prop="size" sortable="custom" :width="split ? 86 : 100"
          ><template #default="{ row }">{{ row.directory ? '—' : bytes(row.size) }}</template></el-table-column
        >
        <el-table-column label="修改时间" prop="modifiedAt" sortable="custom" :width="split ? 144 : 162"
          ><template #default="{ row }">{{ timestamp(row.modifiedAt).slice(0, 16) }}</template></el-table-column
        >
        <el-table-column label="类型" prop="type" sortable="custom" width="96"
          ><template #default="{ row }">{{
            row.directory ? '目录' : extension(row.name).toUpperCase() || '文件'
          }}</template></el-table-column
        >
        <el-table-column label="权限" prop="permissions" width="70" />
        <el-table-column label="" width="48" fixed="right">
          <template #default="{ row }">
            <el-button
              text
              icon="MoreFilled"
              :aria-label="row.name + ' 的操作'"
              @click.stop="showContext(row, null, $event)"
            />
          </template>
        </el-table-column>
        <template #empty>
          <div v-if="error">{{ error }} <el-button link type="primary" @click="load(true)">重新加载</el-button></div>
          <span v-else-if="!loading">当前目录或筛选结果为空</span>
        </template>
      </el-table>
    </div>
    <div class="bar footer">
      <span>{{ total }} 项 {{ selected.length ? ' · 已选 ' + selected.length : '' }}</span>
      <el-pagination
        :current-page="query.page"
        :page-size="query.pageSize"
        :total="total"
        :pager-count="5"
        small
        layout="prev, pager, next"
        @current-change="
          (p: number) => {
            query.page = p
            load()
          }
        "
      />
    </div>
    <Teleport to="body">
      <div
        v-if="context"
        class="context"
        :style="{ left: context.left + 'px', top: context.top + 'px' }"
        @click.stop
        @keydown.esc="closeContext"
      >
        <button
          v-for="a in actions"
          :key="a.value"
          :class="{ danger: a.value === 'delete' }"
          @click="command(a.value)"
        >
          {{ a.label }}
        </button>
      </div>
    </Teleport>
    <DirectoryTree
      v-if="tree"
      :path="query.path"
      :hidden="query.hidden"
      :connection-id="query.connectionId"
      @close="tree = false"
      @select="
        (path) => {
          tree = false
          navigate(path)
        }
      "
    />
  </section>
</template>

<style scoped>
.files {
  display: flex;
  flex-direction: column;
  min-width: 0;
  flex: 1;
  min-height: 0;
}
.drag {
  outline: 2px dashed var(--cw-cobalt);
  outline-offset: -2px;
  background: var(--el-color-primary-light-9);
}
.bar,
.crumbs,
.file {
  display: flex;
  align-items: center;
  gap: 6px;
}
.bar {
  padding: 6px 10px;
}
.bar .el-button + .el-button {
  margin-left: 0;
}
.path {
  background: var(--cw-canvas);
  gap: 0;
  padding: 5px 6px;
}
.path .el-button,
.list .el-button {
  padding: 6px 7px;
}
.crumbs {
  flex: 1;
  white-space: nowrap;
  overflow: auto;
  padding: 5px 8px;
  color: var(--cw-text-muted);
}
button:not(.el-button) {
  border: 0;
  background: none;
  font: inherit;
  color: var(--cw-text);
  padding: 0;
  cursor: pointer;
}
button:not(.el-button):hover {
  color: var(--cw-cobalt);
}
.file {
  max-width: 100%;
  text-align: left;
}
.file span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.file .el-icon {
  font-size: 18px;
  flex: none;
}
.folder {
  color: var(--cw-amber);
}
.doc {
  color: var(--cw-cobalt);
}
.tools,
.footer {
  flex-wrap: wrap;
}
.tools {
  padding-bottom: 10px;
}
.footer {
  justify-content: space-between;
  color: var(--cw-text-muted);
  font-size: 12px;
}
.list {
  flex: 1;
  min-height: 148px;
  overflow: auto;
}
.list :deep(.el-table td.el-table__cell),
.list :deep(.el-table th.el-table__cell) {
  padding: 2px 0;
  height: 38px;
}
.list .el-button {
  min-height: 28px;
  height: 28px;
}
.tools .el-button,
.tools :deep(.el-dropdown .el-button) {
  min-height: 32px;
  height: 32px;
  padding: 6px 12px;
}
.split .tools .el-button,
.split .tools :deep(.el-dropdown .el-button) {
  padding-inline: 8px;
  font-size: 13px;
}
.split .list :deep(.cell) {
  font-size: 12px;
  padding: 0 5px;
}
.list :deep(.cell) {
  padding: 0 8px;
  font-size: 13px;
}
.context {
  position: fixed;
  z-index: 2100;
  display: grid;
  padding: 5px;
  border: 1px solid var(--cw-line);
  background: var(--cw-paper);
  border-radius: 8px;
  box-shadow: var(--cw-shadow-sm);
}
.context button {
  text-align: left;
  padding: 6px 16px;
  font-size: 13px;
  min-width: 138px;
}
.context button:hover {
  background: var(--cw-canvas);
}
.context .danger {
  color: var(--cw-danger);
}
</style>
