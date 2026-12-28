<script setup lang="ts">
import { onScopeDispose } from 'vue'
import type { LoadFunction } from 'element-plus'
import { sftp } from '@/api/sftp'
import { getRequestErrorMessage } from '@/api/request'
const props = defineProps<{ connectionId: number; path: string; hidden?: boolean }>()
const emit = defineEmits<{ select: [path: string]; close: [] }>()
const controller = new AbortController()
onScopeDispose(() => controller.abort())
const expanded = [
  '/',
  ...props.path
    .split('/')
    .filter(Boolean)
    .map((_, index, names) => '/' + names.slice(0, index + 1).join('/')),
]

/** 服务端将目录排在文件之前，遇到第一项文件就可以停止翻页。 */
const load: LoadFunction = async (node, resolve, reject) => {
  if (!node.level) return resolve([{ name: '根目录', path: '/' }])
  const signal = controller.signal
  try {
    const directories = []
    const pageSize = 500
    for (let page = 1; ; page++) {
      const { entries, total } = await sftp.list(
        {
          connectionId: props.connectionId,
          path: node.data.path,
          hidden: props.hidden,
          page,
          pageSize,
          sort: 'name',
          descending: false,
        },
        signal,
      )
      if (signal.aborted) return
      directories.push(...entries.filter((item) => item.directory))
      if (!entries.length || page * pageSize >= total || entries.some((item) => !item.directory)) break
    }
    resolve(directories)
  } catch (e) {
    if (!signal.aborted) {
      reject()
      ElMessage.error(getRequestErrorMessage(e, '读取目录树失败'))
    }
  }
}
</script>

<template>
  <el-drawer :model-value="true" title="浏览目录" size="min(380px, 90vw)" @close="emit('close')">
    <el-tree
      lazy
      :load="load"
      node-key="path"
      :current-node-key="path"
      highlight-current
      :props="{ label: 'name' }"
      :default-expanded-keys="expanded"
      :expand-on-click-node="false"
      @node-click="(item: { path: string }) => emit('select', item.path)"
    >
      <template #default="{ data }">
        <el-icon><Folder /></el-icon><span :title="data.path">{{ data.name }}</span>
      </template>
    </el-tree>
  </el-drawer>
</template>

<style scoped>
.el-icon {
  color: var(--cw-amber);
  margin-right: 6px;
}
span {
  text-overflow: ellipsis;
  white-space: nowrap;
  overflow: hidden;
}
:deep(.el-tree-node__content) {
  height: 36px;
}
</style>
