<script setup lang="ts">
import { computed, nextTick, reactive, ref, watch } from 'vue'
import type { FormInstance } from 'element-plus'
import { getRequestErrorMessage } from '@/api/request'
import { useAuthStore } from '@/store/auth'
import { useAuthSubmissionScope } from '@/composables/useAuthSubmissionScope'

export interface AfterSalesAction {
  title: string
  /** 处理对象，让人在提交前核对单号、订单与金额。 */
  target: string
  /** 提交后会发生什么。 */
  effect: string
  confirmText: string
  permission: string
  danger?: boolean
  /** 有值表示显示说明输入框。 */
  noteLabel?: string
  noteRequired?: boolean
  needInvoiceNo?: boolean
  submit: (form: { note: string; invoiceNo: string }) => Promise<unknown>
}

const props = defineProps<{ action: AfterSalesAction | null }>()
const emit = defineEmits<{ close: []; done: [] }>()

const auth = useAuthStore()
const captureSubmission = useAuthSubmissionScope()
const formRef = ref<FormInstance>()
const form = reactive({ note: '', invoiceNo: '' })
const submitting = ref(false)
const error = ref('')
const allowed = computed(() => !!props.action && auth.hasPermission(props.action.permission))

watch(() => props.action, () => {
  form.note = ''
  form.invoiceNo = ''
  error.value = ''
  submitting.value = false
  void nextTick(() => formRef.value?.clearValidate())
}, { flush: 'sync' })

// 处理权限被收回时撤下弹窗，避免继续提交。
watch(allowed, (value) => {
  if (props.action && !value) emit('close')
})

async function handleSubmit() {
  const action = props.action
  if (!action || !allowed.value || submitting.value) return
  const isCurrentIdentity = captureSubmission()
  const isCurrent = () => isCurrentIdentity() && props.action === action
  submitting.value = true
  error.value = ''
  try {
    const valid = await formRef.value?.validate().catch(() => false)
    if (!valid || !isCurrent()) return
    await action.submit({ note: form.note.trim(), invoiceNo: form.invoiceNo.trim() })
    if (!isCurrent()) return
    ElMessage.success('处理结果已保存')
    emit('done')
    emit('close')
  } catch (cause) {
    if (isCurrent()) error.value = getRequestErrorMessage(cause, '处理未完成，已填写的内容已保留，请重试。')
  } finally {
    if (isCurrent()) submitting.value = false
  }
}
</script>

<template>
  <el-dialog :model-value="!!action" :title="action?.title" width="480px" :show-close="!submitting"
    :close-on-click-modal="!submitting" :close-on-press-escape="!submitting" @close="emit('close')">
    <template v-if="action">
      <p class="action-target">{{ action.target }}</p>
      <p class="action-effect">{{ action.effect }}</p>
      <el-alert v-if="error" :title="error" class="action-error" type="error" :closable="false" show-icon />
      <el-form ref="formRef" :model="form" :disabled="submitting" label-position="top" @submit.prevent>
        <el-form-item v-if="action.needInvoiceNo" label="发票号码" prop="invoiceNo"
          :rules="[{ required: true, whitespace: true, message: '请填写发票号码' }]">
          <el-input v-model="form.invoiceNo" maxlength="64" />
        </el-form-item>
        <el-form-item v-if="action.noteLabel" :label="action.noteLabel" prop="note"
          :rules="action.noteRequired ? [{ required: true, whitespace: true, message: `请填写${action.noteLabel}` }] : []">
          <el-input v-model="form.note" type="textarea" :rows="3" maxlength="500" show-word-limit />
        </el-form-item>
      </el-form>
    </template>
    <template #footer>
      <el-button :disabled="submitting" @click="emit('close')">取消</el-button>
      <el-button class="cw-final-action" :type="action?.danger ? 'danger' : 'primary'" :loading="submitting"
        :disabled="submitting || !allowed" @click="handleSubmit">{{ action?.confirmText }}</el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.action-target {
  margin: 0 0 6px;
  color: var(--cw-text);
  font-weight: 650;
  overflow-wrap: anywhere;
}

.action-effect {
  margin: 0 0 18px;
  color: var(--cw-text-muted);
  line-height: 1.6;
}

.action-error {
  margin-bottom: 18px;
}
</style>
