<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import * as monaco from 'monaco-editor/esm/vs/editor/editor.api'
import EditorWorker from 'monaco-editor/esm/vs/editor/editor.worker?worker'
import 'monaco-editor/esm/vs/editor/contrib/find/browser/findController.js'
import 'monaco-editor/esm/vs/editor/standalone/browser/quickAccess/standaloneGotoLineQuickAccess.js'
import 'monaco-editor/esm/vs/basic-languages/sql/sql.contribution.js'
import 'monaco-editor/esm/vs/basic-languages/ini/ini.contribution.js'
import 'monaco-editor/esm/vs/basic-languages/xml/xml.contribution.js'
import 'monaco-editor/esm/vs/basic-languages/yaml/yaml.contribution.js'
import 'monaco-editor/esm/vs/basic-languages/markdown/markdown.contribution.js'
import 'monaco-editor/esm/vs/basic-languages/javascript/javascript.contribution.js'
import { extension } from './files'

const props = defineProps<{ name: string; modelValue: string; readonly: boolean; original?: string; wrap: boolean }>()
const emit = defineEmits<{ 'update:modelValue': [value: string]; save: [] }>()
const host = ref<HTMLElement>()
const aliases: Record<string, string> = {
  json: 'javascript',
  properties: 'ini',
  conf: 'ini',
  yml: 'yaml',
  md: 'markdown',
}
const suffix = extension(props.name)
const language = aliases[suffix] || suffix || 'plaintext'
let editor: monaco.editor.IStandaloneCodeEditor | undefined
let diff: monaco.editor.IStandaloneDiffEditor | undefined
const models: monaco.editor.ITextModel[] = []
let observer: MutationObserver | undefined
const theme = () => (document.documentElement.classList.contains('dark') ? 'vs-dark' : 'vs')
function model(value: string) {
  const result = monaco.editor.createModel(value, language)
  models.push(result)
  return result
}
onMounted(() => {
  if (suffix === 'log' && !monaco.languages.getLanguages().some((lang) => lang.id === suffix)) {
    monaco.languages.register({ id: 'log' })
    monaco.languages.setMonarchTokensProvider('log', {
      tokenizer: {
        root: [
          [/\b(ERROR|FATAL|SEVERE)\b/, 'invalid'],
          [/\b(WARN|WARNING)\b/, 'number'],
          [/\b(INFO|NOTICE)\b/, 'keyword'],
          [/\b(DEBUG|TRACE)\b/, 'comment'],
          [/\d{4}-\d{2}-\d{2}[\sT]\d{2}:\d{2}:\d{2}/, 'string'],
        ],
      },
    })
  }
  self.MonacoEnvironment ??= { getWorker: () => new EditorWorker() }
  const options: monaco.editor.IStandaloneEditorConstructionOptions = {
    theme: theme(),
    automaticLayout: true,
    readOnly: props.readonly,
    fontSize: 14,
    minimap: { enabled: false },
    scrollBeyondLastLine: false,
    links: false,
    wordWrap: props.wrap ? 'on' : 'off',
    ariaLabel: props.name,
    padding: { top: 10 },
  }
  if (props.original !== undefined) {
    diff = monaco.editor.createDiffEditor(host.value!, { ...options, readOnly: true, ignoreTrimWhitespace: false })
    diff.setModel({ original: model(props.original), modified: model(props.modelValue) })
  } else {
    editor = monaco.editor.create(host.value!, { ...options, model: model(props.modelValue) })
    editor.onDidChangeModelContent(() => emit('update:modelValue', editor!.getValue()))
    editor.addCommand(monaco.KeyMod.CtrlCmd | monaco.KeyCode.KeyS, () => emit('save'))
  }
  observer = new MutationObserver(() => monaco.editor.setTheme(theme()))
  observer.observe(document.documentElement, { attributes: true, attributeFilter: ['class'] })
})
watch(
  () => [props.readonly, props.wrap],
  () => {
    editor?.updateOptions({ readOnly: props.readonly, wordWrap: props.wrap ? 'on' : 'off' })
    if (!props.readonly) editor?.focus()
  },
)
watch(
  () => props.modelValue,
  (value) => {
    if (editor && editor.getValue() !== value) editor.setValue(value)
  },
)
onBeforeUnmount(() => {
  observer?.disconnect()
  diff?.dispose()
  editor?.dispose()
  models.forEach((m) => m.dispose())
})
</script>
<template><div ref="host" class="editor" /></template>
<style scoped>
.editor {
  height: 100%;
  min-height: 260px;
  overflow: hidden;
}
</style>
