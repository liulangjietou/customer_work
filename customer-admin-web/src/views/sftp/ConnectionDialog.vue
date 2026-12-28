<script setup lang="ts">
import { onMounted, ref, reactive, computed } from 'vue'
import { sftp, type Connection, type Draft, type Subject } from '@/api/sftp'
import { getRequestErrorMessage } from '@/api/request'
import { useAuthSubmissionScope } from '@/composables/useAuthSubmissionScope'
import { permissions } from './files'

const props = defineProps<{ original?: Connection; duplicate?: boolean; groups: string[]; canCreate: boolean }>()
const emit = defineEmits<{ close: []; allowlist: []; saved: [id?: number] }>()
const source = props.original
const id = props.duplicate ? undefined : source?.id
const accessOnly = !!id && (!source?.owner || !props.canCreate)
const form = reactive<Draft>({
  name: (source?.name || '') + (props.duplicate ? ' 副本' : ''),
  groupName: source?.groupName || '',
  host: source?.host || '',
  port: source?.port || 22,
  username: source?.username || '',
  remark: source?.remark || '',
  authType: source?.authType || 'PASSWORD',
  fingerprint: source?.fingerprint || '',
  rootPath: source?.rootPath || '.',
  connectTimeoutMs: source?.connectTimeoutMs || 10000,
  readTimeoutMs: source?.readTimeoutMs || 30000,
  dateMode: source?.dateMode || 'MODIFIED',
  dateTemplate: source?.dateTemplate || '/{yyyyMMdd}/',
  grants: props.duplicate ? [] : (source?.grants || []).map((g) => ({ ...g, permissions: [...g.permissions] })),
})
const tab = ref(accessOnly ? 'grants' : 'server')
const subjects = ref<{ users: Subject[]; roles: Subject[] }>({ users: [], roles: [] })
const busy = ref('')
const error = ref('')
const candidate = ref('')
const alive = useAuthSubmissionScope()()
const requiresSecret = computed(
  () => !id || form.authType !== source?.authType || form.fingerprint !== source?.fingerprint,
)
const valid = computed(
  () =>
    form.host &&
    form.port &&
    form.username &&
    form.name &&
    form.rootPath &&
    form.fingerprint &&
    (!requiresSecret.value || (form.authType === 'PASSWORD' ? form.password : form.privateKey)),
)
onMounted(async () => {
  try {
    subjects.value = await sftp.subjects()
  } catch (e) {
    error.value = getRequestErrorMessage(e, '授权列表加载失败')
  }
})

async function run(action: 'test' | 'save' | 'fingerprint') {
  if (busy.value) return
  error.value = ''
  busy.value = action
  try {
    if (action === 'fingerprint') {
      candidate.value = await sftp.fingerprint(form.host, form.port)
      return
    }
    if (form.grants.some((grant) => !grant.subjectId)) throw new Error('请选择授权对象或移除空行')
    const data = {
      ...form,
      password: form.authType === 'PASSWORD' ? form.password || undefined : undefined,
      privateKey: form.authType === 'RSA' ? form.privateKey || undefined : undefined,
      passphrase: form.authType === 'RSA' ? form.passphrase || undefined : undefined,
    }
    if (action === 'test') {
      await sftp.test({ ...data, id })
      if (alive()) ElMessage.success('连接成功')
      return
    }
    let savedId = id
    if (accessOnly) await sftp.saveGrants(id!, form.grants)
    else savedId = (await sftp.saveConnection(data, id)).id
    if (alive()) emit('saved', savedId)
  } catch (e) {
    error.value = getRequestErrorMessage(e, '操作失败，请检查连接配置')
  } finally {
    busy.value = ''
  }
}

async function loadKey(event: Event) {
  const input = event.target as HTMLInputElement
  const file = input.files?.[0]
  input.value = ''
  if (!file) return
  if (file.size > 64 * 1024) return ElMessage.warning('私钥文件请控制在 64 KB 以内')
  form.privateKey = await file.text()
}
</script>

<template>
  <el-dialog
    :model-value="true"
    :title="accessOnly ? '连接授权' : id ? '编辑连接' : '新建连接'"
    width="680px"
    :close-on-click-modal="false"
    :show-close="!busy"
    :close-on-press-escape="!busy"
    @close="emit('close')"
  >
    <el-form label-position="top" :disabled="!!busy" @submit.prevent>
      <el-tabs v-model="tab">
        <el-tab-pane v-if="!accessOnly" name="server" label="服务器">
          <div class="pair">
            <el-form-item label="连接名称" required
              ><el-input v-model.trim="form.name" placeholder="如 生产对账"
            /></el-form-item>
            <el-form-item label="分组"
              ><el-select
                v-model="form.groupName"
                filterable
                allow-create
                default-first-option
                clearable
                placeholder="选择或输入分组"
              >
                <el-option v-for="group in groups" :key="group" :value="group" /> </el-select
            ></el-form-item>
          </div>
          <div class="pair">
            <el-form-item label="域名或 IP" required>
              <el-input v-model.trim="form.host" :disabled="!!id" @input="candidate = form.fingerprint = ''">
                <template v-if="canCreate" #append>
                  <el-button @click="emit('allowlist')">配置白名单</el-button>
                </template>
              </el-input>
            </el-form-item>
            <el-form-item label="端口" required
              ><el-input-number
                v-model="form.port"
                :disabled="!!id"
                :min="1"
                :max="65535"
                @change="candidate = form.fingerprint = ''"
            /></el-form-item>
            <el-form-item label="用户名" required
              ><el-input v-model.trim="form.username" :disabled="!!id" autocomplete="off"
            /></el-form-item>
            <el-form-item label="根目录"
              ><el-input v-model="form.rootPath" :disabled="!!id" placeholder=". 表示登录目录"
            /></el-form-item>
          </div>
          <p v-if="id">修改主机、用户名或根目录请复制新建连接。</p>
          <el-form-item label="主机指纹 SHA-256" required>
            <el-input v-model.trim="form.fingerprint" placeholder="输入可信指纹或获取后核对">
              <template v-if="canCreate" #append
                ><el-button
                  :loading="busy === 'fingerprint'"
                  :disabled="!form.host || !form.port"
                  @click="run('fingerprint')"
                  >获取指纹</el-button
                ></template
              >
            </el-input>
            <div v-if="candidate" class="fingerprint">
              请向服务器管理员核对指纹<br /><code>{{ candidate }}</code>
              <el-button
                type="primary"
                link
                @click="() => { form.fingerprint = candidate; candidate = '' }"
                >核对一致，使用此指纹</el-button
              >
            </div>
          </el-form-item>
          <el-radio-group v-model="form.authType">
            <el-radio value="PASSWORD">密码登录</el-radio><el-radio value="RSA">RSA 私钥</el-radio>
          </el-radio-group>
          <el-form-item v-if="form.authType === 'PASSWORD'" label="登录密码" :required="requiresSecret">
            <el-input
              v-model="form.password"
              type="password"
              show-password
              autocomplete="new-password"
              :placeholder="requiresSecret ? '请输入登录密码' : '留空保留原密码'"
            />
          </el-form-item>
          <template v-else>
            <el-form-item label="私钥" :required="requiresSecret">
              <input type="file" aria-label="读取本地私钥文件" @change="loadKey" />
              <el-input
                v-model="form.privateKey"
                type="textarea"
                :rows="3"
                :placeholder="requiresSecret ? '粘贴 PEM 或 OpenSSH 私钥' : '留空保留原私钥'"
              />
            </el-form-item>
            <el-form-item label="私钥口令"
              ><el-input v-model="form.passphrase" type="password" autocomplete="new-password"
            /></el-form-item>
          </template>
        </el-tab-pane>
        <el-tab-pane v-if="!accessOnly" name="options" label="日期与高级设置">
          <el-form-item label="默认按日期查找">
            <el-radio-group v-model="form.dateMode">
              <el-radio value="MODIFIED">修改时间</el-radio><el-radio value="FILENAME">文件名日期</el-radio
              ><el-radio value="DIRECTORY">日期目录</el-radio>
            </el-radio-group>
          </el-form-item>
          <el-form-item label="相对根目录的日期模板">
            <el-select v-model="form.dateTemplate" filterable allow-create default-first-option>
              <el-option v-for="t in ['/{yyyyMMdd}/', '/{yyyy}/{MM}/{dd}/', '/{yyyy-MM-dd}/']" :key="t" :value="t" />
            </el-select>
            可自行输入，如 /daily/{yyyyMMdd}/
          </el-form-item>
          <div class="pair">
            <el-form-item label="连接超时（毫秒）"
              ><el-input-number v-model="form.connectTimeoutMs" :min="1000" :max="120000" :step="1000"
            /></el-form-item>
            <el-form-item label="读取超时（毫秒）"
              ><el-input-number v-model="form.readTimeoutMs" :min="1000" :max="120000" :step="1000"
            /></el-form-item>
          </div>
          <el-form-item label="备注"><el-input v-model="form.remark" type="textarea" /></el-form-item>
        </el-tab-pane>
        <el-tab-pane name="grants" label="共享与权限">
          <p>默认仅自己可见。受权用户还需要 SFTP 菜单权限。授予管理权限将同时开放全部操作。</p>
          <div v-for="(grant, i) in form.grants" :key="i">
            <div class="grant">
              <el-select v-model="grant.type" style="width: 110px" @change="grant.subjectId = 0">
                <el-option value="USER" label="用户" /><el-option value="ROLE" label="角色" />
              </el-select>
              <el-select
                :model-value="grant.subjectId || undefined"
                filterable
                placeholder="选择授权对象"
                @change="(id: number) => (grant.subjectId = id)"
              >
                <el-option
                  v-for="item in grant.type === 'USER' ? subjects.users : subjects.roles"
                  :key="item.id"
                  :value="item.id"
                  :label="item.label"
                />
              </el-select>
              <el-button type="danger" text @click="form.grants.splice(i, 1)">移除</el-button>
            </div>
            <el-checkbox-group v-model="grant.permissions">
              <el-checkbox v-for="(label, p) in permissions" :key="p" :value="p" :disabled="p === 'READ'">{{
                label
              }}</el-checkbox>
            </el-checkbox-group>
          </div>
          <el-button @click="form.grants.push({ type: 'USER', subjectId: 0, permissions: ['READ'] })"
            >添加授权</el-button
          >
        </el-tab-pane>
      </el-tabs>
    </el-form>
    <el-alert v-if="error" :title="error" type="error" :closable="false" />
    <template #footer>
      <el-button :disabled="!!busy" @click="emit('close')">取消</el-button>
      <el-button
        v-if="!accessOnly && canCreate"
        :disabled="!!busy || !valid"
        :loading="busy === 'test'"
        @click="run('test')"
        >测试连接</el-button
      >
      <el-button
        type="primary"
        :disabled="!!busy || (!accessOnly && !valid)"
        :loading="busy === 'save'"
        @click="run('save')"
        >保存</el-button
      >
    </template>
  </el-dialog>
</template>

<style scoped>
.pair {
  display: grid;
  grid-template-columns: minmax(0, 1.35fr) minmax(0, 1fr);
  gap: 0 16px;
}
.grant {
  display: flex;
  gap: 8px;
  margin-top: 12px;
}
.fingerprint {
  overflow-wrap: anywhere;
  line-height: 1.7;
  padding: 8px;
  color: var(--cw-amber);
}
p {
  color: var(--cw-text-muted);
  margin: 0 0 12px;
}
:deep(.el-input-number) {
  max-width: 100%;
}
@media (max-width: 550px) {
  .pair {
    grid-template-columns: 1fr;
  }
}
</style>
