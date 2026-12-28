<script setup lang="ts">
import { computed, ref, watch } from 'vue'
import Papa from 'papaparse'

const props = defineProps<{ rows?: string[][]; text?: string; row: number; offset?: number; partial?: boolean }>()
const separator = ref('')
const header = ref(!props.offset)
watch(
  () => props.offset,
  (value) => {
    header.value = !value
  },
)
const term = ref('')
const page = ref(1)
const parsed = computed(() => {
  if (!props.text) return undefined
  return Papa.parse<string[]>(props.text, { delimiter: separator.value, skipEmptyLines: true })
})
const table = computed(() => props.rows || parsed.value?.data || [])
const first = computed(() => (!props.rows && header.value ? 1 : 0))
const filtered = computed(() =>
  table.value
    .map((cells, i) => ({ cells, i }))
    .filter(
      ({ cells, i }) =>
        i >= first.value && (!term.value || cells.some((v) => v.toLowerCase().includes(term.value.toLowerCase()))),
    ),
)
const current = computed(() => filtered.value.slice((page.value - 1) * 100, page.value * 100))
watch(filtered, () => {
  page.value = 1
})
</script>
<template>
  <div class="grid">
    <div class="bar">
      <template v-if="!rows">
        <el-select
          v-model="separator"
          style="width: 155px"
          filterable
          allow-create
          default-first-option
          placeholder="输入自定义分隔符"
        >
          <el-option
            v-for="(label, key) in { '': '自动识别', ',': '逗号 ,', '|': '竖线 |', '\t': '制表符', ';': '分号 ;' }"
            :key="key"
            :value="key"
            :label="label"
          />
        </el-select>
        <el-checkbox v-model="header">首行作表头</el-checkbox>
      </template>
      <el-input v-model="term" style="width: 175px" clearable placeholder="搜索当前加载内容" prefix-icon="Search" />
      <span v-if="parsed?.errors.length" class="notice">请核对分隔符或查看原文</span>
      <el-pagination
        v-model:current-page="page"
        small
        layout="total, prev, pager, next"
        :total="filtered.length"
        :page-size="100"
      />
    </div>
    <small v-if="partial" class="notice">分段加载可能截断带引号的跨行记录，行号仅对应本段。请切换原文核对。</small>
    <div class="data">
      <table>
        <thead v-if="first">
          <tr>
            <th>#</th>
            <th v-for="(cell, i) in table[0]?.slice(0, 512)" :key="i">{{ cell }}</th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="record in current" :key="record.i">
            <th>{{ row + record.i + 1 }}</th>
            <td v-for="(cell, j) in record.cells.slice(0, 512)" :key="j">{{ cell }}</td>
          </tr>
        </tbody>
      </table>
      <p v-if="current.some((r) => r.cells.length > 512)">表格仅展示前 512 列</p>
      <p v-if="!current.length">暂无匹配内容</p>
    </div>
  </div>
</template>
<style scoped>
.grid {
  height: 100%;
  display: flex;
  flex-direction: column;
  min-height: 0;
}
.bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin: 6px 0;
}
.data {
  flex: 1;
  overflow: auto;
}
table {
  border-spacing: 0;
  min-width: 100%;
  font-size: 13px;
}
th,
td {
  padding: 6px 12px;
  text-align: left;
  max-width: 480px;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  border-bottom: 1px solid var(--cw-line);
  border-right: 1px solid var(--cw-line);
}
th {
  background: var(--cw-canvas);
  position: sticky;
  top: 0;
  white-space: nowrap;
}
.notice {
  color: var(--cw-amber);
}
</style>
