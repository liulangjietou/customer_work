// @vitest-environment happy-dom
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import type { MemoryConsent, MemoryList } from '@/types/api'
import PrivacyMemoryView from './PrivacyMemory.vue'

const {
  fetchMemoryConsentMock,
  updateMemoryConsentMock,
  fetchMyMemoriesMock,
  deleteMyMemoriesMock,
  exportMyMemoriesMock,
  forgetMemoryMock,
  showToastMock,
  showConfirmDialogMock,
} = vi.hoisted(() => ({
  fetchMemoryConsentMock: vi.fn(),
  updateMemoryConsentMock: vi.fn(),
  fetchMyMemoriesMock: vi.fn(),
  deleteMyMemoriesMock: vi.fn(),
  exportMyMemoriesMock: vi.fn(),
  forgetMemoryMock: vi.fn(),
  showToastMock: vi.fn(),
  showConfirmDialogMock: vi.fn(),
}))

vi.mock('@/api/privacy', () => ({
  MEMORY_CONSENT_VERSION: 'v1',
  fetchMemoryConsent: fetchMemoryConsentMock,
  updateMemoryConsent: updateMemoryConsentMock,
  fetchMyMemories: fetchMyMemoriesMock,
  deleteMyMemories: deleteMyMemoriesMock,
  exportMyMemories: exportMyMemoriesMock,
  forgetMemory: forgetMemoryMock,
}))
vi.mock('vue-router', () => ({ useRouter: () => ({ back: vi.fn() }) }))
vi.mock('vant', () => ({ showToast: showToastMock, showConfirmDialog: showConfirmDialogMock }))

const globalOptions = {
  config: { errorHandler: vi.fn() },
  stubs: {
    'van-nav-bar': { template: '<div></div>' },
    'van-loading': { template: '<span></span>' },
    'van-cell-group': { template: '<div><slot /></div>' },
    'van-cell': {
      props: ['title'],
      template: '<div class="cell"><span class="cell-title">{{ title }}<slot name="title" /></span><slot name="label" /><slot name="right-icon" /></div>',
    },
    'van-tag': { template: '<span><slot /></span>' },
    'van-button': { emits: ['click'], template: '<button @click="$emit(\'click\')"><slot /></button>' },
    'van-switch': {
      props: ['modelValue'],
      template: '<button class="switch" @click="$emit(\'update:modelValue\', !modelValue)"></button>',
    },
  },
}

function consent(granted: boolean): MemoryConsent {
  return {
    granted,
    consentVersion: granted ? 'v1' : null,
    grantedAtMs: granted ? 1 : null,
    withdrawnAtMs: null,
    updatedAtMs: 1,
  }
}

const memories: MemoryList = { memories: ['常用地址：望京'], facts: ['偏好短回复'], profile: '', count: 2 }

describe('PrivacyMemory', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    showConfirmDialogMock.mockResolvedValue(undefined)
  })

  /**
   * 这个页面存在的理由：生产强制 consent-required，服务端查不到同意记录时 fail-closed，
   * 而此前 H5 没有任何一处调用授权接口——长期记忆整条链路在生产静默空转。
   */
  it('进入页面即查询同意状态', async () => {
    fetchMemoryConsentMock.mockResolvedValue(consent(false))

    mount(PrivacyMemoryView, { global: globalOptions })
    await flushPromises()

    expect(fetchMemoryConsentMock).toHaveBeenCalledTimes(1)
  })

  it('未授权时不请求记忆内容', async () => {
    fetchMemoryConsentMock.mockResolvedValue(consent(false))

    mount(PrivacyMemoryView, { global: globalOptions })
    await flushPromises()

    expect(fetchMyMemoriesMock).not.toHaveBeenCalled()
  })

  it('已授权时加载已记住的内容', async () => {
    fetchMemoryConsentMock.mockResolvedValue(consent(true))
    fetchMyMemoriesMock.mockResolvedValue(memories)

    const wrapper = mount(PrivacyMemoryView, { global: globalOptions })
    await flushPromises()

    expect(fetchMyMemoriesMock).toHaveBeenCalled()
    expect(wrapper.text()).toContain('常用地址：望京')
  })

  it('开启授权会调用后端并刷新内容', async () => {
    fetchMemoryConsentMock.mockResolvedValue(consent(false))
    updateMemoryConsentMock.mockResolvedValue(consent(true))
    fetchMyMemoriesMock.mockResolvedValue(memories)

    const wrapper = mount(PrivacyMemoryView, { global: globalOptions })
    await flushPromises()
    await wrapper.find('.switch').trigger('click')
    await flushPromises()

    expect(updateMemoryConsentMock).toHaveBeenCalledWith(true)
    expect(showToastMock).toHaveBeenCalledWith('已开启个性化记忆')
  })

  /** 撤回是真删除，不是只关一个开关位——必须先让用户确认。 */
  it('关闭授权前必须二次确认', async () => {
    fetchMemoryConsentMock.mockResolvedValue(consent(true))
    fetchMyMemoriesMock.mockResolvedValue(memories)
    updateMemoryConsentMock.mockResolvedValue(consent(false))

    const wrapper = mount(PrivacyMemoryView, { global: globalOptions })
    await flushPromises()
    await wrapper.find('.switch').trigger('click')
    await flushPromises()

    expect(showConfirmDialogMock).toHaveBeenCalled()
    expect(updateMemoryConsentMock).toHaveBeenCalledWith(false)
  })

  it('用户取消确认时不调用后端', async () => {
    fetchMemoryConsentMock.mockResolvedValue(consent(true))
    fetchMyMemoriesMock.mockResolvedValue(memories)
    showConfirmDialogMock.mockRejectedValue(new Error('cancel'))

    const wrapper = mount(PrivacyMemoryView, { global: globalOptions })
    await flushPromises()
    await wrapper.find('.switch').trigger('click')
    await flushPromises()

    expect(updateMemoryConsentMock).not.toHaveBeenCalled()
  })

  it('清空后按服务端的实际授权状态显示', async () => {
    fetchMemoryConsentMock.mockResolvedValueOnce(consent(true)).mockResolvedValue(consent(false))
    fetchMyMemoriesMock.mockResolvedValue(memories)
    deleteMyMemoriesMock.mockResolvedValue(undefined)

    const wrapper = mount(PrivacyMemoryView, { global: globalOptions })
    await flushPromises()
    await wrapper.findAll('button').find((b) => b.text() === '清空已记住的内容')!.trigger('click')
    await flushPromises()

    expect(deleteMyMemoriesMock).toHaveBeenCalledTimes(1)
    expect(fetchMemoryConsentMock).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).not.toContain('常用地址：望京')
  })

  it('导出内容保存为 JSON 文件', async () => {
    fetchMemoryConsentMock.mockResolvedValue(consent(true))
    fetchMyMemoriesMock.mockResolvedValue(memories)
    exportMyMemoriesMock.mockResolvedValue({ memories: ['常用地址：望京'] })
    const createObjectURL = vi.spyOn(URL, 'createObjectURL').mockReturnValue('blob:memory')
    const click = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => undefined)

    const wrapper = mount(PrivacyMemoryView, { global: globalOptions })
    await flushPromises()
    await wrapper.findAll('button').find((b) => b.text() === '导出已记住的内容')!.trigger('click')
    await flushPromises()

    expect(click).toHaveBeenCalledTimes(1)
    const blob = createObjectURL.mock.calls[0][0] as Blob
    expect(JSON.parse(await blob.text())).toEqual({ memories: ['常用地址：望京'] })
  })

  it('删除一条后只重新读取内容，不影响授权', async () => {
    fetchMemoryConsentMock.mockResolvedValue(consent(true))
    fetchMyMemoriesMock
      .mockResolvedValueOnce({ ...memories, facts: ['常用地址：望京', '偏好短回复'], count: 3 })
      .mockResolvedValue({ memories: [], facts: ['偏好短回复'], profile: '', count: 1 })
    forgetMemoryMock.mockResolvedValue({ deleted: true })

    const wrapper = mount(PrivacyMemoryView, { global: globalOptions })
    await flushPromises()
    expect(wrapper.text().split('常用地址：望京')).toHaveLength(2)
    await wrapper.find('[aria-label="删除记忆：常用地址：望京"]').trigger('click')
    await flushPromises()

    expect(forgetMemoryMock).toHaveBeenCalledExactlyOnceWith('常用地址：望京')
    expect(deleteMyMemoriesMock).not.toHaveBeenCalled()
    expect(wrapper.text()).not.toContain('常用地址：望京')
    expect(wrapper.text()).toContain('偏好短回复')
  })

  it('取消确认时不删除', async () => {
    fetchMemoryConsentMock.mockResolvedValue(consent(true))
    fetchMyMemoriesMock.mockResolvedValue(memories)
    showConfirmDialogMock.mockRejectedValue(new Error('cancel'))

    const wrapper = mount(PrivacyMemoryView, { global: globalOptions })
    await flushPromises()
    await wrapper.find('[aria-label="删除记忆：偏好短回复"]').trigger('click')
    await flushPromises()

    expect(forgetMemoryMock).not.toHaveBeenCalled()
  })

  it('只有助手整理的印象时也展示，并能清空', async () => {
    fetchMemoryConsentMock.mockResolvedValue(consent(true))
    fetchMyMemoriesMock.mockResolvedValue({ memories: [], facts: [], profile: '- 住在杭州', count: 0 })

    const wrapper = mount(PrivacyMemoryView, { global: globalOptions })
    await flushPromises()

    expect(wrapper.text()).toContain('- 住在杭州')
    expect(wrapper.text()).not.toContain('暂无内容')
    expect(wrapper.text()).toContain('清空已记住的内容')
  })

  it('加载失败时给出重试入口', async () => {
    fetchMemoryConsentMock.mockRejectedValue(new Error('network'))

    const wrapper = mount(PrivacyMemoryView, { global: globalOptions })
    await flushPromises()

    expect(wrapper.text()).toContain('加载失败')
  })
})
