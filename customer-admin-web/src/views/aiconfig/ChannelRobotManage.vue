<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useCrudPage } from '@/composables/useCrudPage'
import { useQueryState } from '@/composables/useQueryState'
import { useAuthStore } from '@/store/auth'
import CrudLoadState from '@/components/CrudLoadState.vue'
import type { FormInstance } from 'element-plus'
import {
  createChannelRobot,
  deleteChannelRobot,
  pageChannelRobots,
  updateChannelRobot,
} from '@/api/channel-robot'
import { pageAgents } from '@/api/agent'
import type {
  AgentVO,
  PageQuery,
  ChannelRobotSaveRequest,
  ChannelRobotVO,
  ChannelType,
} from '@/types/api'

// 渠道类型元数据：列表标签、表单下拉，以及各渠道对同一字段的不同叫法。
interface ChannelTypeMeta {
  value: ChannelType
  label: string
  tagType: 'success' | 'info' | 'warning'
  appKeyLabel: string
  appKeyPlaceholder: string
}
const channelTypes: ChannelTypeMeta[] = [
  { value: 'dingtalk', label: '钉钉', tagType: 'success', appKeyLabel: 'AppKey', appKeyPlaceholder: '钉钉应用 AppKey / ClientId' },
  { value: 'wechat', label: '微信', tagType: 'warning', appKeyLabel: 'AppID', appKeyPlaceholder: '公众号 AppID' },
  { value: 'wecom', label: '企业微信', tagType: 'info', appKeyLabel: '应用标识', appKeyPlaceholder: 'CorpID:AgentId，如 ww1234567890abcdef:1000002' },
]
function channelMetaOf(type: ChannelType): ChannelTypeMeta {
  return channelTypes.find((c) => c.value === type) ?? channelTypes[0]
}

// 启用中的智能体下拉：value 取 agentCode（后端绑定关系存的是 agentCode，非 id）。
const auth = useAuthStore()
/** 企业微信应用标识：企业 ID 与应用 AgentId，与后端校验规则一致。 */
const WECOM_APP_KEY = /^[A-Za-z0-9_-]{1,64}:\d{1,9}$/
/** 由平台回调推送消息的渠道，都要校验回调 Token；企业微信只有加密一种回调形式。 */
const usesCallback = (type: ChannelType) => type !== 'dingtalk'
const usesEncryptedCallback = (value: ChannelRobotSaveRequest) =>
  value.channelType === 'wecom' || (value.channelType === 'wechat' && value.callbackMode === 'safe')
const agentQuery = useQueryState(async () => (await pageAgents({ pageNum: 1, pageSize: 100 })).list,
  () => [] as AgentVO[])
const { data: agentOptions, loading: agentLoading, error: agentError } = agentQuery
function agentNameOf(agentCode: string): string {
  return agentOptions.value.find((a) => a.agentCode === agentCode)?.agentName ?? agentCode
}

async function loadAgentOptions() {
  if (auth.hasPermission('agent:view')) await agentQuery.load()
}

watch([() => auth.token, () => auth.loginGeneration, () => auth.permissions.join('\0')], () => {
  void loadAgentOptions()
}, { flush: 'sync' })

const formRef = ref<FormInstance>()
// hasSecret 仅用于编辑时展示「已配置」标识，不随表单提交。
const editingHasSecret = ref(false)
const editingHasEncodingAesKey = ref(false)

function emptyForm(): ChannelRobotSaveRequest {
  return {
    channelType: 'dingtalk',
    robotName: '',
    appKey: '',
    appSecret: '',
    robotCode: '',
    callbackMode: 'plaintext',
    encodingAesKey: '',
    agentCode: '',
    sessionMode: 'continuous',
    status: 1,
    remark: '',
  }
}
const {
  loading, loadError, submitting, deletingId, list, total, query, dialogVisible, dialogMode, form,
  loadList, handleSearch, openCreate: openCreateBase, openEdit: openEditBase, handleSubmit, handleDelete,
} = useCrudPage<ChannelRobotVO, PageQuery & { channelType: string }, ChannelRobotSaveRequest>({
  page: async ({ pageNum = 1, pageSize = 10, keyword, channelType }) => {
    const result = await pageChannelRobots({ current: pageNum, size: pageSize, keyword, channelType })
    return { list: result.records, total: result.total, pageNum, pageSize }
  },
  formRef,
  create: value => createChannelRobot(toPayload(value)),
  update: (id, value) => updateChannelRobot(id, toPayload(value)),
  remove: row => deleteChannelRobot(row.id),
  initQuery: () => ({ pageNum: 1, pageSize: 10, channelType: '', keyword: '' }),
  initForm: emptyForm,
  toForm: row => ({ channelType: row.channelType, robotName: row.robotName, appKey: row.appKey, appSecret: '',
    robotCode: row.robotCode, callbackMode: row.callbackMode ?? 'plaintext', encodingAesKey: '', agentCode: row.agentCode,
    sessionMode: row.sessionMode ?? 'continuous', status: row.status, remark: row.remark }),
  beforeSubmit: (mode, value) => {
    if (mode === 'create' && !value.appSecret) {
      ElMessage.warning('新建渠道机器人必须填写 AppSecret')
      return false
    }
    if (usesEncryptedCallback(value) && (mode === 'create' || !editingHasEncodingAesKey.value) && !value.encodingAesKey?.trim()) {
      ElMessage.warning('加密回调必须填写 EncodingAESKey')
      return false
    }
    return true
  },
  deleteConfirm: row => `确认删除渠道机器人「${row.robotName}」？`,
})

/** 渠道特有的空值与回调契约在 API 调用边界处理，不改写用户当前输入。 */
function toPayload(value: ChannelRobotSaveRequest): ChannelRobotSaveRequest {
  const callback = usesCallback(value.channelType)
  const appKey = value.appKey.trim()
  return { ...value, appKey, robotCode: value.robotCode?.trim() || (callback ? '' : appKey),
    callbackMode: value.channelType === 'wecom' ? 'safe' : callback ? value.callbackMode : 'plaintext',
    encodingAesKey: usesEncryptedCallback(value) ? value.encodingAesKey?.trim() : null }
}

const isWechat = computed(() => form.channelType === 'wechat')
// 回调类渠道的 RobotCode 字段存的是「回调 Token」，必填且不自动回填 AppKey。
const isCallbackChannel = computed(() => usesCallback(form.channelType))
const needsEncodingAesKey = computed(() => usesEncryptedCallback(form))
const formChannel = computed(() => channelMetaOf(form.channelType))
const appKeyRules = computed(() => [
  { required: true, message: `请输入${formChannel.value.appKeyLabel}` },
  ...(form.channelType === 'wecom'
    ? [{ pattern: WECOM_APP_KEY, message: '格式应为 CorpID:AgentId，AgentId 为数字' }] : []),
])

function openCreate() {
  editingHasSecret.value = false
  editingHasEncodingAesKey.value = false
  openCreateBase()
}

function openEdit(row: ChannelRobotVO) {
  editingHasSecret.value = row.hasSecret
  editingHasEncodingAesKey.value = row.hasEncodingAesKey
  openEditBase(row)
}

const dialogTitle = computed(() => (dialogMode.value === 'edit' ? '编辑渠道机器人' : '新建渠道机器人'))

onMounted(() => {
  loadList()
  loadAgentOptions()
})
</script>

<template>
  <div class="page">
    <CrudLoadState :error="loadError" :has-stale-data="list.length > 0" :loading="loading" @retry="loadList" />
    <CrudLoadState :error="agentError" :has-stale-data="agentOptions.length > 0" :loading="agentLoading" @retry="loadAgentOptions" />
    <el-alert type="info" :closable="false" show-icon title="钉钉机器人接入指引">
      <template #default>
        <div>1. 到钉钉开放平台创建「企业内部应用」。</div>
        <div>2. 为应用添加「机器人」能力。</div>
        <div>3. 消息接收模式选择 <strong>Stream 模式</strong>（无需公网回调地址）。</div>
        <div>4. 把应用的 AppKey / AppSecret / RobotCode 填入本页并绑定要对话的智能体即可。</div>
      </template>
    </el-alert>

    <el-alert type="warning" :closable="false" show-icon title="微信公众号接入指引">
      <template #default>
        <div>
          1. 申请
          <a href="https://mp.weixin.qq.com/debug/cgi-bin/sandbox?t=sandbox/login" target="_blank" rel="noreferrer"
            >微信公众平台测试号</a
          >（或使用已认证服务号），拿到 AppID / AppSecret。
        </div>
        <div>
          2. 在「接口配置信息」填写 URL 与 Token：URL =
          <code>https://&lt;公网域名&gt;/api/channels/wechat/&lt;AppID&gt;/callback</code>，Token 自定义。
        </div>
        <div>3. 建议在公众平台选择「安全模式」，并把 Token 与 43 位 EncodingAESKey 一并填入本页；明文模式仅用于兼容。</div>
        <div>4. 回调需公网可达，本地开发请用内网穿透（如 ngrok / natapp）把 8081 暴露出去。</div>
      </template>
    </el-alert>

    <el-alert type="info" :closable="false" show-icon title="企业微信接入指引">
      <template #default>
        <div>1. 在企业微信管理后台创建自建应用，记下企业 ID（CorpID）、应用 AgentId 与 Secret。</div>
        <div>
          2. 在应用的「接收消息」里填写 URL：
          <code>https://&lt;公网域名&gt;/api/channels/wecom/&lt;CorpID&gt;/&lt;AgentId&gt;/callback</code>，并生成 Token 与 EncodingAESKey。
        </div>
        <div>3. 先在本页保存并启用机器人，约 30 秒后再到企业微信点「保存」，否则地址验证会失败。</div>
        <div>4. 把 customer-channel 的出口 IP 加入应用的「企业可信 IP」，否则消息能收到但发不出去。</div>
      </template>
    </el-alert>

    <el-card>
      <div class="toolbar">
        <el-select v-model="query.channelType" placeholder="全部渠道" clearable style="width: 140px" @change="handleSearch">
          <el-option v-for="c in channelTypes" :key="c.value" :label="c.label" :value="c.value" />
        </el-select>
        <el-input
          v-model="query.keyword"
          placeholder="按机器人名称/AppKey搜索"
          style="width: 240px"
          clearable
          @keyup.enter="handleSearch"
        />
        <el-button type="primary" @click="handleSearch">搜索</el-button>
        <div class="toolbar-actions">
          <el-button v-permission="'channel-robot:add'" class="cw-final-action" type="primary" @click="openCreate">新增机器人</el-button>
        </div>
      </div>

      <el-table v-if="!loadError || list.length > 0" v-loading="loading" :data="list" class="data-table" empty-text="暂无符合条件的渠道机器人">
        <el-table-column label="渠道类型" width="110" align="center">
          <template #default="{ row }: { row: ChannelRobotVO }">
            <el-tag :type="channelMetaOf(row.channelType).tagType">{{ channelMetaOf(row.channelType).label }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="robotName" label="机器人名称" min-width="140" show-overflow-tooltip class-name="primary-column" />
        <el-table-column prop="appKey" label="AppKey" min-width="160" show-overflow-tooltip />
        <el-table-column prop="robotCode" label="RobotCode" min-width="160" show-overflow-tooltip />
        <el-table-column label="回调模式" width="100" align="center">
          <template #default="{ row }: { row: ChannelRobotVO }">
            <el-tag v-if="usesCallback(row.channelType)" :type="row.callbackMode === 'safe' ? 'success' : 'warning'" effect="plain">
              {{ row.callbackMode === 'safe' ? '安全' : '明文' }}
            </el-tag>
            <span v-else>—</span>
          </template>
        </el-table-column>
        <el-table-column label="绑定智能体" min-width="140">
          <template #default="{ row }: { row: ChannelRobotVO }">
            {{ agentNameOf(row.agentCode) }}
          </template>
        </el-table-column>
        <el-table-column label="会话模式" width="100" align="center">
          <template #default="{ row }: { row: ChannelRobotVO }">
            <el-tag :type="row.sessionMode === 'per_message' ? 'warning' : 'success'" effect="plain">
              {{ row.sessionMode === 'per_message' ? '单次问答' : '持续会话' }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="状态" width="90" align="center">
          <template #default="{ row }: { row: ChannelRobotVO }">
            <el-tag :type="row.status === 1 ? 'success' : 'info'">{{ row.status === 1 ? '启用' : '停用' }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column prop="remark" label="备注" min-width="120" show-overflow-tooltip />
        <el-table-column prop="updateTime" label="更新时间" width="170" />
        <el-table-column label="操作" width="140" fixed="right">
          <template #default="{ row }: { row: ChannelRobotVO }">
            <el-button v-permission="'channel-robot:edit'" link type="primary" @click="openEdit(row)">编辑</el-button>
            <el-button v-permission="'channel-robot:delete'" link type="danger" :loading="deletingId === row.id" @click="handleDelete(row)">删除</el-button>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination
        v-if="!loadError || list.length > 0"
        v-model:current-page="query.pageNum"
        v-model:page-size="query.pageSize"
        :total="total"
        layout="total, prev, pager, next"
        class="pagination"
        @current-change="loadList"
      />
    </el-card>

    <el-dialog v-model="dialogVisible" :title="dialogTitle" width="560px">
      <el-form ref="formRef" :disabled="submitting" :model="form" label-width="124px">
        <el-form-item label="渠道类型" prop="channelType" :rules="[{ required: true, message: '请选择渠道类型' }]">
          <el-select v-model="form.channelType" style="width: 100%">
            <el-option
              v-for="c in channelTypes"
              :key="c.value"
              :label="c.label"
              :value="c.value"
            />
          </el-select>
        </el-form-item>
        <el-form-item label="机器人名称" prop="robotName" :rules="[{ required: true, message: '请输入机器人名称' }]">
          <el-input v-model="form.robotName" placeholder="用于识别，如「客服钉钉机器人」" />
        </el-form-item>
        <el-form-item
          :label="formChannel.appKeyLabel"
          prop="appKey"
          :rules="appKeyRules"
        >
          <el-input v-model="form.appKey" :placeholder="formChannel.appKeyPlaceholder" />
        </el-form-item>
        <el-form-item label="AppSecret">
          <el-input
            v-model="form.appSecret!"
            type="password"
            show-password
            :placeholder="dialogMode === 'edit' ? '留空表示不修改' : '必填'"
          />
          <div v-if="dialogMode === 'edit' && editingHasSecret" class="form-tip">
            <el-tag type="success" size="small">已配置</el-tag>
            <span>已保存 AppSecret，留空则沿用现有值</span>
          </div>
        </el-form-item>
        <el-form-item
          :label="isCallbackChannel ? '回调 Token' : 'RobotCode'"
          prop="robotCode"
          :rules="isCallbackChannel ? [{ required: true, message: '请输入回调 Token' }] : []"
        >
          <el-input
            v-model="form.robotCode!"
            :placeholder="isCallbackChannel ? '与平台回调配置里的 Token 完全一致' : '留空则与 AppKey 一致'"
          />
          <div class="form-tip">
            {{
              isCallbackChannel
                ? '即公众平台「接口配置信息」或企业微信「接收消息」里的 Token，参与回调签名校验。'
                : '钉钉 Stream 模式下 RobotCode 通常与 AppKey 相同，留空提交时自动填为 AppKey。'
            }}
          </div>
        </el-form-item>
        <el-form-item v-if="isWechat" label="回调模式">
          <el-radio-group v-model="form.callbackMode!">
            <el-radio value="safe">安全模式</el-radio>
            <el-radio value="plaintext">明文兼容</el-radio>
          </el-radio-group>
          <div class="form-tip">生产建议安全模式：消息签名校验后使用 AES 解密，并核对密文中的 AppID。</div>
        </el-form-item>
        <el-form-item v-if="needsEncodingAesKey" label="EncodingAESKey">
          <el-input
            v-model="form.encodingAesKey!"
            type="password"
            show-password
            maxlength="43"
            :placeholder="dialogMode === 'edit' ? '留空表示不修改' : '平台生成的 43 位 EncodingAESKey'"
          />
          <div v-if="dialogMode === 'edit' && editingHasEncodingAesKey" class="form-tip">
            <el-tag type="success" size="small">已配置</el-tag>
            <span>已加密保存，留空则沿用现有值</span>
          </div>
        </el-form-item>
        <el-form-item label="绑定智能体" prop="agentCode" :rules="[{ required: true, message: '请选择要绑定的智能体' }]">
          <el-select v-model="form.agentCode" placeholder="请选择智能体" style="width: 100%"
            :loading="agentLoading" :disabled="agentLoading || !auth.hasPermission('agent:view')">
            <el-option
              v-for="agent in agentOptions"
              :key="agent.agentCode"
              :label="agent.agentName"
              :value="agent.agentCode"
              :disabled="agent.status !== 1"
            >
              <span>{{ agent.agentName }}</span>
              <span v-if="agent.status !== 1" style="float: right; color: var(--el-text-color-placeholder); font-size: 12px">已停用</span>
            </el-option>
          </el-select>
          <span v-if="!auth.hasPermission('agent:view')" class="el-form-item__error">当前账号无智能体查看权限，保留已有绑定。</span>
        </el-form-item>
        <el-form-item label="会话模式">
          <el-radio-group v-model="form.sessionMode!">
            <el-radio value="continuous">持续会话</el-radio>
            <el-radio value="per_message">单次问答</el-radio>
          </el-radio-group>
          <div class="form-tip">
            持续会话：同一用户多轮对话携带历史上下文，发「/new」可重置；单次问答：每条消息都是全新上下文，响应更快。
          </div>
        </el-form-item>
        <el-form-item label="状态">
          <el-switch v-model="form.status!" :active-value="1" :inactive-value="0" />
        </el-form-item>
        <el-form-item label="备注">
          <el-input v-model="form.remark!" type="textarea" :rows="2" />
        </el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dialogVisible = false">取消</el-button>
        <el-button class="cw-final-action" type="primary" :loading="submitting" @click="handleSubmit">保存机器人</el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
/* 长回调地址可以换行，避免说明区域被 el-alert 的边界裁切。 */
:deep(.el-alert__content) {
  min-width: 0;
  overflow-wrap: anywhere;
}

:deep(.el-alert code) {
  white-space: normal;
  overflow-wrap: anywhere;
}

.toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 16px;
}

.toolbar-actions {
  display: flex;
  gap: 8px;
  margin-left: auto;
}

.data-table {
  min-width: 0;
  max-width: 100%;
}

:deep(.primary-column .cell) {
  color: var(--cw-text);
  font-weight: 650;
}

.form-tip {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--el-text-color-secondary);
  font-size: 12px;
  line-height: 1.5;
  margin-top: 4px;
}

@media (max-width: 767px) {
  .toolbar-actions {
    margin-left: 0;
  }

  .toolbar-actions > .el-button {
    flex: 1 1 auto;
    margin-left: 0;
  }
}
</style>
