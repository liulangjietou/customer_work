<script setup lang="ts">
import { ref, computed, onMounted, onScopeDispose } from 'vue'
import { onBeforeRouteLeave } from 'vue-router'
import { sftp, type Address, type Locations, type Connection, type Entry } from '@/api/sftp'
import { getRequestErrorMessage } from '@/api/request'
import { useAuthSubmissionScope } from '@/composables/useAuthSubmissionScope'
import { download, singleDownload } from './downloads'
import { folderDownloads, useQueue, type Job } from './transfers'
import { can, pathName } from './files'
import AllowlistDialog from './AllowlistDialog.vue'
import ConnectionDialog from './ConnectionDialog.vue'
import ConnectionRail from './ConnectionRail.vue'
import FileAction from './FileAction.vue'
import FilePane from './FilePane.vue'
import FilePreview from './FilePreview.vue'
import QueueBar from './QueueBar.vue'
import TransferDialog from './TransferDialog.vue'

defineProps<{ canCreate: boolean }>()
interface Tab {
  key: number
  connection: Connection
  path: string
}
interface FileRequest {
  address: Address
  entries: Entry[]
  action: string
}
interface TransferRequest {
  source: Address
  target?: Address
  entries: Entry[]
  kind: 'copy' | 'move' | 'sync' | 'upload'
  files?: File[]
}
let serial = 0
let generation = 0
const tabs = ref<Tab[]>([])
const left = ref<number>()
const right = ref<number>()
const active = ref<'left' | 'right'>('left')
const small = () => window.innerWidth < 960
const rail = ref(!small())
const split = ref(false)
const expanded = ref(false)
const creating = ref(false)
const managingHosts = ref(false)
const allowlist = ref<InstanceType<typeof AllowlistDialog>>()
const refresh = ref(0)
const error = ref('')
const connections = ref<Connection[]>([])
const locations = ref<Locations>({ bookmarks: [], recent: [] })
const busy = ref(false)
const pendingAction = ref<FileRequest>()
const pendingTransfer = ref<TransferRequest>()
const preview = ref<{ connection: Connection; path: string; create: boolean }>()
const viewer = ref<InstanceType<typeof FilePreview>>()
const opened = ref<{ connection: Connection; path: string }[]>([])
const queue = useQueue(() => refresh.value++)
const alive = useAuthSubmissionScope()()
const controller = new AbortController()
const scanning = ref(false)
const activeKey = computed(() => (active.value === 'left' ? left.value : right.value))
const other = computed(() => tabs.value.find((t) => t.key === (active.value === 'left' ? right.value : left.value)))
const current = computed(() => tabs.value.find((t) => t.key === activeKey.value))
const address = (tab: Tab) => ({ connectionId: tab.connection.id, path: tab.path })
const favorite = (tab: Tab) =>
  locations.value.bookmarks.find((item) => item.connectionId === tab.connection.id && item.path === tab.path)

function activate(key: number) {
  if (left.value === key) active.value = 'left'
  else if (right.value === key) active.value = 'right'
  else if (active.value === 'right') right.value = key
  else left.value = key
}
function open(value: Address, force = false) {
  const connection = connections.value.find((c) => c.id === value.connectionId)
  if (!connection) return
  const existing = !force && tabs.value.find((t) => t.connection.id === connection.id && t.path === value.path)
  if (existing) activate(existing.key)
  else {
    tabs.value.push({ key: ++serial, connection, path: value.path })
    activate(serial)
  }
  if (small()) rail.value = false
}
function closeTab(key: number) {
  tabs.value = tabs.value.filter((t) => t.key !== key)
  if (left.value === key) left.value = tabs.value.find((t) => t.key !== right.value)?.key
  if (right.value === key) right.value = undefined
  if (!left.value || !right.value) {
    left.value ??= right.value
    right.value = undefined
    active.value = 'left'
    split.value = false
  }
  if (!tabs.value.length) rail.value = true
}
function toggleSplit() {
  if (split.value) {
    left.value = activeKey.value
    active.value = 'left'
    right.value = undefined
  } else if (current.value) {
    const next = tabs.value.find((t) => t.key !== left.value)
    const here = address(current.value)
    active.value = 'right'
    if (next) right.value = next.key
    else open(here, true)
    if (window.innerWidth < 1400) rail.value = false
  }
  split.value = !!right.value
}
function report(e: unknown) {
  if (alive() && !(e instanceof DOMException && e.name === 'AbortError'))
    ElMessage.error(getRequestErrorMessage(e, '操作失败'))
}
async function reload(id?: number) {
  busy.value = true
  error.value = ''
  try {
    connections.value = await sftp.connections()
    for (const tab of tabs.value) {
      const fresh = connections.value.find((item) => item.id === tab.connection.id)
      if (!fresh) closeTab(tab.key)
      else tab.connection = fresh
    }
    opened.value = opened.value.filter((file) => connections.value.some((item) => item.id === file.connection.id))
    if (id) open({ connectionId: id, path: '/' })
    else if (!tabs.value.length && connections.value[0]) open({ connectionId: connections.value[0].id, path: '/' })
    await loadPlaces()
  } catch (e) {
    error.value = getRequestErrorMessage(e, '加载连接失败')
  } finally {
    busy.value = false
  }
}
async function loadPlaces() {
  const ticket = ++generation
  try {
    const result = await sftp.locations()
    if (ticket === generation) locations.value = result
  } catch (e) {
    report(e)
  }
}
async function bookmark(tab?: Tab, removeId?: number) {
  try {
    const id = removeId || (tab && favorite(tab)?.id)
    if (id) await sftp.unbookmark(id)
    else if (tab) await sftp.bookmark(address(tab))
    if (alive()) await loadPlaces()
  } catch (e) {
    report(e)
  }
}
function transfer(tab: Tab, kind: TransferRequest['kind'], entries: Entry[], files?: File[]) {
  activate(tab.key)
  const target = split.value && other.value && kind !== 'upload' ? address(other.value) : undefined
  pendingTransfer.value = { source: address(tab), target, entries, kind, files }
}
function enqueue(jobs: Job[]) {
  pendingTransfer.value = undefined
  queue.add(jobs)
}
function view(connection: Connection, path: string, create = false) {
  preview.value = { connection, path, create }
  pendingAction.value = undefined
  if (!create && !opened.value.some((file) => file.path === path && file.connection.id === connection.id)) {
    opened.value.push({ connection, path })
  }
}
async function action(tab: Tab, name: string, entries: Entry[]) {
  activate(tab.key)
  if (name === 'copy' || name === 'move') return transfer(tab, name, entries)
  if (name !== 'download') {
    pendingAction.value = { address: address(tab), action: name, entries }
    return
  }
  try {
    scanning.value = true
    const connectionId = tab.connection.id
    if (entries.length === 1 && !entries[0]!.directory) {
      const item = entries[0]!
      return enqueue([await singleDownload({ connectionId, path: item.path }, item.name, item.size, item.modifiedAt)])
    }
    enqueue(
      entries.some((item) => item.directory)
        ? await folderDownloads(connectionId, entries, controller.signal)
        : entries.map((item) => download({ connectionId, path: item.path }, item.name, item.size, item.modifiedAt)),
    )
  } catch (e) {
    report(e)
  } finally {
    scanning.value = false
  }
}

const inProgress = () =>
  !!(allowlist.value?.pending || viewer.value?.dirty || viewer.value?.saving || scanning.value || queue.pending)
function beforeUnload(event: BeforeUnloadEvent) {
  if (inProgress()) {
    event.preventDefault()
    event.returnValue = true
  }
}
onBeforeRouteLeave(() => !inProgress() || window.confirm('离开页面将中止传输或丢弃未保存的修改，确定离开？'))
onMounted(() => {
  void reload()
  window.addEventListener('beforeunload', beforeUnload)
})
onScopeDispose(() => {
  controller.abort()
  window.removeEventListener('beforeunload', beforeUnload)
})
</script>
<template>
  <div class="sftp-page" :class="{ expanded }" v-loading="busy || scanning">
    <div class="top">
      <el-button text icon="Menu" @click="rail = !rail">服务器</el-button>
      <el-button v-if="canCreate" text type="primary" icon="Plus" @click="creating = true">新建连接</el-button>
      <el-button v-if="canCreate" text icon="Lock" @click="managingHosts = true">内网白名单</el-button>
      <div class="tabs">
        <div
          v-for="tab in tabs"
          :key="tab.key"
          class="tab"
          :class="{ current: activeKey === tab.key, shown: left === tab.key || right === tab.key }"
        >
          <button :title="tab.path" @click="activate(tab.key)">{{ tab.connection.name }}</button>
          <button aria-label="关闭标签" @click="closeTab(tab.key)">×</button>
        </div>
      </div>
      <el-dropdown
        v-if="connections.length"
        trigger="click"
        @command="(id: number) => open({ connectionId: id, path: '/' }, true)"
      >
        <el-button text icon="Plus" title="打开新标签" aria-label="打开新标签" />
        <template #dropdown
          ><el-dropdown-menu>
            <el-dropdown-item v-for="c in connections" :key="c.id" :command="c.id">{{ c.name }}</el-dropdown-item>
          </el-dropdown-menu></template
        >
      </el-dropdown>
      <el-button text icon="Grid" :type="split ? 'primary' : 'default'" :disabled="!current" @click="toggleSplit">{{
        split ? '单窗口' : '双窗口'
      }}</el-button>
      <el-button
        v-if="split && current && other && can(current.connection, 'DOWNLOAD')"
        text
        type="primary"
        icon="Switch"
        @click="transfer(current, 'sync', [])"
        >对比同步</el-button
      >
      <el-button
        text
        :icon="expanded ? 'ScaleToOriginal' : 'FullScreen'"
        title="切换全屏"
        aria-label="切换全屏"
        @click="expanded = !expanded"
      />
    </div>
    <el-alert v-if="error" type="error" :closable="false"
      ><span>{{ error }}</span> <el-button link @click="reload()">重新加载</el-button></el-alert
    >
    <div class="workspace">
      <ConnectionRail
        v-show="rail"
        :connections="connections"
        :locations="locations"
        :current="current?.connection.id"
        :can-create="canCreate"
        @allowlist="managingHosts = true"
        @reload="reload"
        @navigate="(where) => open(where)"
        @remove="(id) => bookmark(undefined, id)"
      />
      <div v-if="!current && !busy" class="empty">
        <el-empty
          :description="
            connections.length
              ? '从服务器列表打开连接'
              : canCreate
                ? '添加一台服务器，开始浏览远程文件'
                : '暂无可用连接，请联系管理员授权'
          "
        >
          <el-button v-if="canCreate && !connections.length" type="primary" @click="creating = true"
            >添加服务器</el-button
          >
        </el-empty>
      </div>
      <div
        v-for="tab in tabs"
        v-show="tab.key === left || tab.key === right"
        :key="tab.key"
        class="pane"
        :class="{ focused: split && tab.key === activeKey }"
        :style="{ order: tab.key === right ? 2 : 1 }"
        @pointerdown="activate(tab.key)"
      >
        <div v-if="split" class="caption">{{ tab.connection.name }} · {{ tab.connection.host }}</div>
        <FilePane
          :initial="tab.path"
          :connection="tab.connection"
          :refresh="refresh"
          :favorite="!!favorite(tab)"
          :split="split"
          @path="(path) => (tab.path = path)"
          @loaded="loadPlaces()"
          @bookmark="bookmark(tab)"
          @open="(entry) => view(tab.connection, entry.path)"
          @upload="(files) => transfer(tab, 'upload', [], files)"
          @action="(cmd, entries) => action(tab, cmd, entries)"
        />
      </div>
    </div>
    <div v-if="opened.length" class="tabs opened">
      <div v-for="(file, i) in opened" :key="file.connection.id + file.path" class="tab">
        <button :title="file.connection.name + file.path" @click="view(file.connection, file.path)">
          {{ pathName(file.path) }}
        </button>
        <button aria-label="移除文件标签" @click="opened.splice(i, 1)">×</button>
      </div>
    </div>
    <QueueBar :queue="queue" />
    <AllowlistDialog v-if="canCreate && managingHosts" ref="allowlist" @close="managingHosts = false" />
    <ConnectionDialog
      v-if="creating"
      :groups="[...new Set(connections.map((c) => c.groupName).filter(Boolean))]"
      :can-create="canCreate"
      @allowlist="managingHosts = true"
      @close="creating = false"
      @saved="
        (id) => {
          creating = false
          reload(id)
        }
      "
    />
    <FileAction
      v-if="pendingAction"
      v-bind="pendingAction"
      @close="pendingAction = undefined"
      @changed="() => { pendingAction = undefined; refresh++ }"
      @create="(path) => view(current!.connection, path, true)"
    />
    <FilePreview
      v-if="preview"
      ref="viewer"
      v-bind="preview"
      @queue="enqueue"
      @changed="refresh++"
      @close="preview = undefined"
    />
    <TransferDialog
      v-if="pendingTransfer"
      v-bind="pendingTransfer"
      :connections="connections"
      @close="pendingTransfer = undefined"
      @queue="enqueue"
    />
  </div>
</template>
<style scoped>
.sftp-page {
  height: calc(100dvh - 198px);
  min-height: 540px;
  display: flex;
  flex-direction: column;
  position: relative;
  overflow: hidden;
  border: 1px solid var(--cw-line);
  border-radius: var(--cw-radius-md);
  background: var(--cw-paper);
  color: var(--cw-text);
  font-size: 13px;
  box-shadow: var(--cw-shadow-xs);
}
.expanded {
  position: fixed;
  inset: 0;
  z-index: 1800;
  height: 100dvh;
  max-width: none !important;
}
.top,
.tabs,
.tab,
.workspace {
  display: flex;
  align-items: center;
}
.top {
  border-bottom: 1px solid var(--cw-line);
  gap: 4px;
  padding: 6px;
  flex-wrap: wrap;
}
.top .el-button {
  margin: 0;
  padding: 6px 9px;
}
.tabs {
  min-width: 80px;
  flex: 1;
  gap: 4px;
  overflow: auto;
}
.tab {
  padding: 0 4px;
  white-space: nowrap;
  background: var(--cw-canvas);
  border-radius: 5px;
}
.tab button {
  background: transparent;
  color: inherit;
  padding: 7px;
  border: none;
  font: inherit;
  cursor: pointer;
  overflow: hidden;
  max-width: 180px;
  text-overflow: ellipsis;
  vertical-align: middle;
}
.tab button:hover,
.shown {
  color: var(--cw-cobalt);
}
.current {
  color: var(--cw-on-primary);
  background: var(--cw-cobalt-solid);
}
.current button:hover {
  color: inherit;
}
.workspace {
  flex: 1;
  min-height: 0;
  align-items: stretch;
  overflow: auto;
}
.pane,
.empty {
  display: flex;
  flex-direction: column;
  flex: 1;
  min-width: 0;
}
.pane {
  border-left: 1px solid var(--cw-line);
  overflow: auto;
}
.empty {
  justify-content: center;
}
.caption {
  padding: 7px 12px;
  color: var(--cw-text-muted);
  background: var(--cw-canvas);
}
.focused .caption {
  background: var(--el-color-primary-light-9);
  color: var(--cw-cobalt);
  box-shadow: inset 0 2px var(--cw-cobalt);
}
.opened {
  flex: none;
  border-top: 1px solid var(--cw-line);
  padding: 4px 8px;
}
@media (max-width: 960px) {
  .sftp-page {
    height: auto;
    min-height: 560px;
  }
  .workspace {
    flex-direction: column;
    flex: none;
  }
  .workspace :deep(aside) {
    width: 100%;
    max-height: 210px;
    border-bottom: 1px solid var(--cw-line);
  }
  .pane {
    flex: none;
    height: 610px;
  }
  .top .tabs {
    order: 2;
    flex-basis: 100%;
  }
  .expanded {
    height: 100dvh;
    overflow: auto;
  }
}
</style>
