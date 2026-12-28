<script setup lang="ts">
import { ref, computed } from 'vue'
import { sftp, type Connection, type Address, type Locations, type LogEntry } from '@/api/sftp'
import { getRequestErrorMessage } from '@/api/request'
import { useAuthSubmissionScope } from '@/composables/useAuthSubmissionScope'
import { can, timestamp } from './files'
import ConnectionDialog from './ConnectionDialog.vue'

const props = defineProps<{ connections: Connection[]; locations: Locations; current?: number; canCreate: boolean }>()
const emit = defineEmits<{ allowlist: []; reload: [id?: number]; navigate: [address: Address]; remove: [id: number] }>()
const alive = useAuthSubmissionScope()()
const dialog = ref<{ original?: Connection; duplicate?: boolean }>()
const logs = ref<LogEntry[]>()
const term = ref('')
const groups = computed(() => {
  const result = new Map<string, Connection[]>()
  for (const item of props.connections) {
    if (
      ![item.name, item.host, item.groupName].some((label) => label?.toLowerCase().includes(term.value.toLowerCase()))
    )
      continue
    const key = item.groupName || '未分组'
    if (!result.has(key)) result.set(key, [])
    result.get(key)!.push(item)
  }
  return result
})
function name(id: number) {
  return props.connections.find((item) => item.id === id)?.name
}
async function action(cmd: string, item: Connection) {
  try {
    if (cmd === 'delete') {
      const ok = await ElMessageBox.confirm('确认移除连接 “' + item.name + '” 及关联配置？', '移除连接', {
        type: 'warning',
      }).then(
        () => true,
        () => false,
      )
      if (!ok || !alive()) return
      await sftp.removeConnection(item.id)
      if (alive()) emit('reload')
    } else if (cmd === 'logs') logs.value = await sftp.logs(item.id)
    else dialog.value = { original: item, duplicate: cmd === 'copy' }
  } catch (e) {
    if (alive()) ElMessage.error(getRequestErrorMessage(e, '操作失败'))
  }
}
</script>
<template>
  <aside>
    <el-input v-model="term" prefix-icon="Search" placeholder="查找连接" clearable />
    <template v-for="[group, items] of groups" :key="group">
      <div class="label">{{ group }}</div>
      <div v-for="item in items" :key="item.id" class="line" :class="{ active: item.id === current }">
        <button
          class="link"
          :title="item.username + '@' + item.host + ':' + item.port + ' ' + (item.remark || '')"
          @click="emit('navigate', { connectionId: item.id, path: '/' })"
        >
          <el-icon><Monitor /></el-icon
          ><span
            >{{ item.name }}<small>{{ item.host }}</small></span
          >
        </button>
        <el-dropdown
          v-if="can(item, 'MANAGE') || canCreate"
          trigger="click"
          @command="(cmd: string) => action(cmd, item)"
        >
          <el-button text icon="MoreFilled" :aria-label="item.name + ' 设置'" />
          <template #dropdown
            ><el-dropdown-menu>
              <el-dropdown-item v-if="can(item, 'MANAGE')" command="edit">{{
                item.owner && canCreate ? '编辑与授权' : '管理授权'
              }}</el-dropdown-item>
              <el-dropdown-item v-if="canCreate" command="copy">复制为新连接</el-dropdown-item>
              <el-dropdown-item v-if="can(item, 'MANAGE')" command="logs">操作记录</el-dropdown-item>
              <el-dropdown-item v-if="item.owner && canCreate" command="delete" divided>移除连接</el-dropdown-item>
            </el-dropdown-menu></template
          >
        </el-dropdown>
      </div>
    </template>
    <template v-for="key in ['bookmarks', 'recent'] as const" :key="key">
      <div v-if="locations[key].length" class="label">{{ key === 'bookmarks' ? '收藏目录' : '最近访问' }}</div>
      <div v-for="item in locations[key]" :key="item.id" class="line">
        <button class="link" :title="item.path" @click="emit('navigate', item)">
          <el-icon><StarFilled v-if="key === 'bookmarks'" /><Clock v-else /></el-icon>
          <span
            >{{ item.path }}<small>{{ name(item.connectionId) }}</small></span
          >
        </button>
        <el-button
          v-if="key === 'bookmarks'"
          text
          icon="Close"
          aria-label="取消收藏"
          @click="emit('remove', item.id)"
        />
      </div>
    </template>
    <ConnectionDialog
      v-if="dialog"
      v-bind="dialog"
      :groups="[...groups.keys()]"
      :can-create="canCreate"
      @allowlist="emit('allowlist')"
      @close="dialog = undefined"
      @saved="
        (id) => {
          dialog = undefined
          emit('reload', id)
        }
      "
    />
    <el-drawer
      v-if="logs"
      :model-value="true"
      title="最近 100 条操作记录"
      size="min(760px,97vw)"
      @close="logs = undefined"
    >
      <el-table :data="logs">
        <el-table-column label="时间" width="175"
          ><template #default="{ row }">{{ timestamp(row.createdAt) }}</template></el-table-column
        >
        <el-table-column prop="userId" label="用户 ID" width="105" />
        <el-table-column prop="action" label="操作" width="105" />
        <el-table-column prop="path" label="路径" min-width="160" />
        <el-table-column label="结果" width="65"
          ><template #default="{ row }">{{ row.success ? '成功' : '失败' }}</template></el-table-column
        >
      </el-table>
    </el-drawer>
  </aside>
</template>
<style scoped>
aside {
  padding: 10px 8px;
  overflow: auto;
  width: 206px;
  border-right: 1px solid var(--cw-line);
  flex: none;
}
.label {
  font-size: 12px;
  color: var(--cw-text-muted);
  padding: 17px 8px 6px;
  font-weight: 600;
}
.line {
  display: flex;
  align-items: center;
  gap: 4px;
  border-radius: 6px;
}
.link {
  background: none;
  color: inherit;
  font: inherit;
  border: 0;
  padding: 8px;
  text-align: left;
  cursor: pointer;
  flex: 1;
  min-width: 0;
  display: flex;
  gap: 8px;
  align-items: center;
}
.line .el-button {
  padding: 4px;
  width: 26px;
}
.link span,
small {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.link small {
  display: block;
  color: var(--cw-text-muted);
  margin-top: 3px;
  font-size: 11px;
}
.link .el-icon {
  font-size: 16px;
  flex: none;
}
.line:hover {
  background: var(--cw-canvas);
}
.active {
  background: var(--el-color-primary-light-9);
  color: var(--cw-cobalt);
}
</style>
