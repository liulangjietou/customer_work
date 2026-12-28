<script setup lang="ts">
import { computed, ref } from 'vue'
import { sftp, type Address, type Entry, type Change } from '@/api/sftp'
import { getRequestErrorMessage } from '@/api/request'
import { bytes, join, renamed, timestamp, validName } from './files'
import { useAuthSubmissionScope } from '@/composables/useAuthSubmissionScope'

const props = defineProps<{ address: Address; action: string; entries: Entry[] }>()
const emit = defineEmits<{ close: []; changed: []; create: [path: string] }>()
const titles: Record<string, string> = {
  new: '新建文本文件',
  mkdir: '新建目录',
  delete: '删除',
  chmod: '修改权限',
  stat: '文件属性',
  rename: '重命名',
}
const entry = props.entries[0]
const many = props.entries.length > 1
const value = ref(
  props.action === 'rename'
    ? many
      ? '{name}_{n}{ext}'
      : entry!.name
    : props.action === 'chmod'
      ? entry!.permissions
      : '',
)
const error = ref('')
const changed = ref(0)
const busy = ref(false)
const alive = useAuthSubmissionScope()()
const names = computed(() => props.entries.map((item, i) => (many ? renamed(item, value.value, i) : value.value)))
async function submit() {
  if (busy.value) return
  const { action, address, entries } = props
  busy.value = true
  try {
    if (action === 'mkdir' || action === 'new') {
      if (!validName(value.value)) throw new Error('请输入有效名称，不可包含路径')
      const path = join(address.path, value.value)
      if (action === 'new') return emit('create', path)
      await sftp.change({ ...address, path, action })
    } else {
      if (action === 'chmod' && !/^[0-7]{3}$/.test(value.value)) throw new Error('请输入三位八进制权限，如 644')
      if (action === 'rename' && (!names.value.every(validName) || new Set(names.value).size !== entries.length))
        throw new Error('名称无效或重复')
      for (; changed.value < entries.length; changed.value++) {
        if (!alive()) return
        const item = entries[changed.value]!
        const change: Change = {
          connectionId: address.connectionId,
          path: item.path,
          action: action as Change['action'],
        }
        if (action === 'rename') {
          if (item.name === names.value[changed.value]) continue
          change.target = join(address.path, names.value[changed.value]!)
        }
        if (action === 'chmod') change.mode = value.value
        await sftp.change(change)
      }
    }
    if (alive()) emit('changed')
  } catch (e) {
    error.value = (changed.value ? '已处理 ' + changed.value + ' 项，' : '') + getRequestErrorMessage(e, '操作失败')
  } finally {
    busy.value = false
  }
}
</script>
<template>
  <el-dialog
    :model-value="true"
    :title="titles[action]"
    width="520px"
    :show-close="!busy"
    :close-on-click-modal="false"
    :close-on-press-escape="!busy"
    @close="changed ? emit('changed') : emit('close')"
  >
    <p>{{ address.path }} {{ entries.length ? ' · ' + entries.length + ' 项' : '' }}</p>
    <template v-if="action === 'stat' && entry">
      <p>{{ entry.name }}</p>
      <p>大小 {{ bytes(entry.size) }} · 修改于 {{ timestamp(entry.modifiedAt) }}</p>
      <p>权限 {{ entry.permissions }} · UID {{ entry.uid }} · GID {{ entry.gid }}</p>
    </template>
    <template v-else>
      <el-alert
        v-if="action === 'delete'"
        type="warning"
        title="将从服务器删除以下项目，包括目录里的所有文件。此操作无法撤销。"
        :closable="false"
      />
      <template v-else>
        <p v-if="many && action === 'rename'">{name} 原文件名，{n} 序号，{ext} 扩展名（含点）</p>
        <el-input
          v-model="value"
          :disabled="busy || !!changed"
          :placeholder="action === 'chmod' ? '三位八进制权限' : '请输入名称'"
          @keyup.enter="submit"
        />
      </template>
      <div class="items">
        <p v-for="(item, i) in entries" :key="item.path">
          {{ item.name }} <template v-if="action === 'rename'">→ {{ names[i] }}</template>
        </p>
      </div>
      <el-alert v-if="error" :title="error" type="error" :closable="false" />
    </template>
    <template #footer>
      <el-button :disabled="busy" @click="changed ? emit('changed') : emit('close')">关闭</el-button>
      <el-button
        v-if="action !== 'stat'"
        :type="action === 'delete' ? 'danger' : 'primary'"
        :loading="busy"
        @click="submit"
        >{{ action === 'delete' ? '确认删除' : '确定' }}</el-button
      >
    </template>
  </el-dialog>
</template>
<style scoped>
p {
  overflow-wrap: anywhere;
}
.items {
  max-height: 240px;
  overflow: auto;
}
</style>
