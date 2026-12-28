<script setup lang="ts">
import type { Query } from '@/api/sftp'
import { computed, ref } from 'vue'
import { dateAgo, datePath } from './files'

const props = defineProps<{ template: string }>()
const query = defineModel<Query>({ required: true })
const emit = defineEmits<{ load: []; navigate: [path: string] }>()
const advanced = ref(false)
const selectedDay = ref('')
const range = computed(() => [query.value.from || '', query.value.to || ''])
const directory = computed(() => query.value.dateMode === 'DIRECTORY')
function dates(start?: string, end?: string) {
  if (directory.value && start) {
    selectedDay.value = start
    emit('navigate', datePath(props.template || '/{yyyyMMdd}/', start))
  } else {
    query.value.from = start || undefined
    query.value.to = end || start || undefined
    emit('load')
  }
}
function reset() {
  query.value.extension = undefined
  query.value.name = undefined
  query.value.minSize = undefined
  query.value.maxSize = undefined
  query.value.hidden = false
  selectedDay.value = ''
  dates()
}
</script>

<template>
  <div class="bar">
    <el-input
      v-model="query.name"
      clearable
      prefix-icon="Search"
      placeholder="搜索文件名"
      style="flex: 1; min-width: 122px"
      @clear="emit('load')"
      @keyup.enter="emit('load')"
    />
    <el-select v-model="query.dateMode" style="width: 124px" @change="dates()">
      <el-option label="修改时间" value="MODIFIED" /><el-option label="文件名日期" value="FILENAME" /><el-option
        label="日期目录"
        value="DIRECTORY"
      />
    </el-select>
    <input
      v-if="!directory"
      aria-label="起始日期"
      type="date"
      :value="range[0]"
      :max="range[1]"
      @change="dates(($event.target as HTMLInputElement).value, range[1])"
    />
    <input
      v-if="!directory"
      aria-label="截止日期"
      type="date"
      :value="range[1]"
      :min="range[0]"
      @change="dates(range[0], ($event.target as HTMLInputElement).value)"
    />
    <input
      v-else
      aria-label="目录日期"
      type="date"
      :value="selectedDay"
      @change="dates(($event.target as HTMLInputElement).value)"
    />
    <el-popover trigger="click" width="180">
      <template #reference><el-button text icon="Calendar" title="快捷日期" aria-label="快捷日期" /></template>
      <el-button text @click="dates(dateAgo(0))">今天</el-button
      ><el-button text @click="dates(dateAgo(1))">昨天</el-button>
      <template v-if="!directory">
        <el-button v-for="days in [7, 30]" :key="days" text @click="dates(dateAgo(days - 1), dateAgo(0))"
          >最近 {{ days }} 天</el-button
        >
      </template>
    </el-popover>
    <el-button
      :type="advanced || query.extension || query.minSize || query.maxSize || query.hidden ? 'primary' : 'default'"
      icon="Filter"
      text
      title="更多筛选"
      aria-label="更多筛选"
      @click="advanced = !advanced"
    />
    <el-button @click="emit('load')">查询</el-button>
    <el-button
      v-if="
        advanced ||
        query.name ||
        query.from ||
        query.to ||
        query.extension ||
        query.minSize ||
        query.maxSize ||
        query.hidden
      "
      text
      @click="reset"
      >清除</el-button
    >
  </div>
  <div v-if="advanced" class="bar">
    <el-input
      v-model="query.extension"
      clearable
      placeholder="扩展名 csv"
      style="width: 120px"
      @keyup.enter="emit('load')"
    />
    <el-input-number
      v-model="query.minSize"
      placeholder="最小字节数"
      :min="0"
      :controls="false"
      style="width: 110px"
    />
    <el-input-number
      v-model="query.maxSize"
      placeholder="最大字节数"
      :min="0"
      :controls="false"
      style="width: 110px"
    />
    <el-checkbox v-model="query.hidden" @change="emit('load')">显示隐藏文件</el-checkbox>
  </div>
</template>

<style scoped>
.bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
  padding: 6px 10px;
}
.el-button + .el-button {
  margin-left: 0;
}
.el-button.is-text {
  padding-inline: 8px;
}
input {
  font: inherit;
  font-size: 12px;
  color: var(--cw-text);
  background: var(--cw-paper);
  border: 1px solid var(--cw-line-strong);
  border-radius: 5px;
  padding: 4px;
  width: 121px;
  height: 32px;
}
</style>
