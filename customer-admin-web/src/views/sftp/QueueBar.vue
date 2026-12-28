<script setup lang="ts">
import { getRequestErrorMessage } from '@/api/request'
import type { Task, useQueue } from './transfers'
import { bytes } from './files'

const props = defineProps<{ queue: ReturnType<typeof useQueue> }>()
async function remove(task: Task) {
  try {
    await task.cleanup?.()
    props.queue.tasks = props.queue.tasks.filter((t) => t !== task)
  } catch (e) {
    ElMessage.error(getRequestErrorMessage(e, '暂存文件清理失败'))
  }
}
</script>
<template>
  <div class="queue">
    <div class="head">
      <el-button text :icon="queue.expanded ? 'ArrowDown' : 'ArrowUp'" @click="queue.expanded = !queue.expanded">
        传输队列 · {{ queue.pending }} 进行中
      </el-button>
      <span>{{ queue.tasks.filter((t) => t.state === '已完成').length }} 完成</span>
      <span v-if="queue.tasks.some((t) => t.state === '失败')" class="danger"
        >{{ queue.tasks.filter((t) => t.state === '失败').length }} 失败</span
      >
      <el-button
        v-if="queue.expanded"
        link
        @click="queue.tasks = queue.tasks.filter((t) => !['已完成', '已跳过'].includes(t.state))"
        >清除已完成</el-button
      >
    </div>
    <div v-if="queue.expanded" class="body">
      <div v-if="!queue.tasks.length" class="row">暂无传输任务</div>
      <div class="row" v-for="(item, index) in queue.tasks" :key="index">
        <span class="title" :title="item.title">{{ item.title }}</span>
        <span v-if="item.size">{{ bytes(item.progress) }} / {{ bytes(item.size) }}</span>
        <el-progress
          v-if="item.state === '传输中'"
          style="width: 120px"
          :percentage="Math.floor((100 * item.progress) / (item.size || 1))"
          :indeterminate="!item.progress"
        />
        <span v-if="item.speed && item.state === '传输中'">{{ bytes(item.speed) }}/s</span>
        <span :class="{ danger: item.reason }">{{ item.state }} {{ item.result }} {{ item.reason }}</span>
        <el-button v-if="['传输中', '等待'].includes(item.state)" link @click="queue.cancel(item)">中止</el-button>
        <template v-else-if="item.state !== '已完成' && item.state !== '已跳过'">
          <el-button link type="primary" @click="queue.retry(item)">重试</el-button>
          <el-button link @click="remove(item)">移除</el-button>
        </template>
      </div>
    </div>
  </div>
</template>
<style scoped>
.queue {
  border-top: 1px solid var(--cw-line);
  font-size: 12px;
  color: var(--cw-text-muted);
}
.head,
.row {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  padding: 4px 12px;
}
.head {
  background: var(--cw-canvas);
}
.body {
  max-height: 180px;
  overflow: auto;
}
.row {
  padding: 10px 15px;
  border-top: 1px solid var(--cw-line);
}
.title {
  flex: 1;
  min-width: 120px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--cw-text);
}
.danger {
  color: var(--cw-danger);
}
</style>
