<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import type { InputInstance } from 'element-plus'
import * as icons from '@element-plus/icons-vue'
import { useMenuStore } from '@/store/menu'
import MenuTree from './MenuTree.vue'
import {
  buildNavigationSections,
  filterNavigationNodes,
  resolveNavigationSectionKey,
  type NavigationSection,
  type NavigationSectionKey,
} from './navigationModel'

const emit = defineEmits<{
  stateChange: [state: { compactViewport: boolean; overlayOpen: boolean; collapsed: boolean }]
  requestMainFocus: []
}>()

const route = useRoute()
const router = useRouter()
const menuStore = useMenuStore()
const COMPACT_VIEWPORT_QUERY = '(max-width: 1023px)'
const navigationSections = computed(() => buildNavigationSections(menuStore.tree))
const selectedSectionKey = ref<NavigationSectionKey>('overview')
const sectionCollapsed = ref(false)
const contextQuery = ref('')
// 首帧就按真实视口计算，避免窄屏先渲染完整侧栏、挂载后再突然收起。
const compactViewport = ref(
  typeof window !== 'undefined' &&
    typeof window.matchMedia === 'function' &&
    window.matchMedia(COMPACT_VIEWPORT_QUERY).matches,
)
const overlayOpen = ref(false)
const contextSearchInput = ref<InputInstance>()
const navigationShell = ref<HTMLElement>()
let compactViewportQuery: MediaQueryList | null = null
let overlayTrigger: HTMLElement | null = null

// SQL 通用查询页靠 defineKey 区分菜单，高亮必须保留 query；普通页面仍按 path 对齐。
const activePath = computed(() => (route.path === '/sql/query' ? route.fullPath : route.path))
const isNavigationCompact = computed(() => menuStore.collapsed || compactViewport.value)
const isDesktopCollapsed = computed(() => menuStore.collapsed && !compactViewport.value)
const currentSection = computed(
  () =>
    navigationSections.value.find((section) => section.key === selectedSectionKey.value) ??
    navigationSections.value[0],
)
// 手动收起只隐藏分组内容，保留当前选中项和页面。
const expandedSectionKey = computed(() =>
  sectionCollapsed.value ||
  currentSection.value?.directPath ||
  (isNavigationCompact.value && !overlayOpen.value)
    ? null
    : selectedSectionKey.value,
)
const showWorkspaceHistory = computed(
  () => expandedSectionKey.value === 'agents' && route.name === 'Workspace',
)
const asideWidth = computed(() =>
  compactViewport.value
    ? '0px'
    : isDesktopCollapsed.value
      ? 'var(--cw-nav-rail-width)'
      : 'var(--cw-shell-expanded-width)',
)
const filteredContextNodes = computed(() =>
  currentSection.value
    ? filterNavigationNodes(currentSection.value.menuNodes, contextQuery.value).flatMap((node) =>
        node.children?.length ? node.children : [node],
      )
    : [],
)

// 后台传入的名称只在图标库中解析，避免 Vue 将未知名称当成 HTML 标签。
function railIcon(name: string) {
  return icons[name as keyof typeof icons] ?? icons.Folder
}

function syncSectionFromRoute() {
  const key = resolveNavigationSectionKey(navigationSections.value, route.fullPath, route.path)
  selectedSectionKey.value = navigationSections.value.some((section) => section.key === key)
    ? key
    : 'overview'
}

function setContextSearchInput(input: unknown) {
  contextSearchInput.value = (input ?? undefined) as InputInstance | undefined
}

function focusContextSearch() {
  void nextTick(() => contextSearchInput.value?.focus())
}

function openOverlay(trigger: HTMLElement | null) {
  // 移动端先由顶栏按钮打开完整抽屉，随后点击生命周期阶段时不能把焦点归还目标
  // 覆盖成抽屉内部按钮；否则关闭抽屉后焦点会落到不可见元素。
  if (!overlayOpen.value) {
    overlayTrigger = trigger
  }
  sectionCollapsed.value = false
  overlayOpen.value = true
  focusContextSearch()
}

function closeOverlay(focusTarget: 'trigger' | 'main' | 'none' = 'trigger') {
  overlayOpen.value = false
  const trigger = overlayTrigger
  overlayTrigger = null
  if (focusTarget === 'trigger' && trigger?.isConnected) {
    void nextTick(() => trigger.focus())
  } else if (focusTarget === 'main') {
    void nextTick(() => emit('requestMainFocus'))
  }
}

// 路由变化与菜单热刷新都重新按真实树归属分区；从覆盖层完成导航时把焦点交给新页面。
watch(
  () => route.fullPath,
  () => {
    syncSectionFromRoute()
    sectionCollapsed.value = false
    contextQuery.value = ''
    if (overlayOpen.value) {
      closeOverlay('main')
    } else {
      overlayTrigger = null
    }
  },
  { immediate: true },
)
watch(() => menuStore.tree, syncSectionFromRoute)

watch(
  [compactViewport, overlayOpen, () => menuStore.collapsed],
  ([isCompactViewport, isOverlayOpen, isCollapsed]) => {
    emit('stateChange', {
      compactViewport: isCompactViewport,
      overlayOpen: isOverlayOpen,
      collapsed: isCollapsed,
    })
  },
  { immediate: true },
)

function toggleSection(section: NavigationSection, event: MouseEvent) {
  const { key, directPath } = section
  if (directPath) {
    selectedSectionKey.value = key
    if (overlayOpen.value) closeOverlay('main')
    void router.push(directPath)
    return
  }

  if (expandedSectionKey.value === key) {
    // 桌面图标栏的浮层只显示子菜单，移动端抽屉还要保留一级分组。
    if (isDesktopCollapsed.value) {
      closeOverlay()
    } else {
      sectionCollapsed.value = true
    }
    return
  }

  selectedSectionKey.value = key
  sectionCollapsed.value = false
  contextQuery.value = ''
  if (isNavigationCompact.value) {
    openOverlay(event.currentTarget instanceof HTMLElement ? event.currentTarget : null)
  }
}

function toggleFromHeader(event: MouseEvent) {
  if (compactViewport.value) {
    if (overlayOpen.value) {
      closeOverlay()
    } else {
      openOverlay(event.currentTarget instanceof HTMLElement ? event.currentTarget : null)
    }
    return
  }
  menuStore.toggleCollapsed()
  closeOverlay('none')
}

function updateCompactViewport(event: MediaQueryListEvent | MediaQueryList) {
  compactViewport.value = event.matches
  if (!event.matches) {
    closeOverlay('none')
  }
}

function handleEscape(event: KeyboardEvent) {
  if (!event.defaultPrevented && event.key === 'Escape' && overlayOpen.value) {
    event.preventDefault()
    closeOverlay()
  }
}

function handleNavigationKeydown(event: KeyboardEvent) {
  if (!compactViewport.value || !overlayOpen.value || event.key !== 'Tab') return
  const focusable = Array.from(
    navigationShell.value?.querySelectorAll<HTMLElement>(
      'button:not(:disabled), a[href], input:not(:disabled), [tabindex]:not([tabindex="-1"])',
    ) ?? [],
  ).filter((element) => element.offsetParent !== null)
  if (focusable.length === 0) return

  const first = focusable[0]
  const last = focusable[focusable.length - 1]
  if (event.shiftKey && document.activeElement === first) {
    event.preventDefault()
    last.focus()
  } else if (!event.shiftKey && document.activeElement === last) {
    event.preventDefault()
    first.focus()
  }
}

onMounted(() => {
  compactViewportQuery = window.matchMedia(COMPACT_VIEWPORT_QUERY)
  updateCompactViewport(compactViewportQuery)
  compactViewportQuery.addEventListener('change', updateCompactViewport)
  window.addEventListener('keydown', handleEscape)
})

onBeforeUnmount(() => {
  compactViewportQuery?.removeEventListener('change', updateCompactViewport)
  window.removeEventListener('keydown', handleEscape)
})

defineExpose({ toggleFromHeader })
</script>

<template>
  <el-aside
    :width="asideWidth"
    class="layout-aside"
    :class="{
      'is-compact': isNavigationCompact,
      'is-desktop-collapsed': isDesktopCollapsed,
      'is-mobile': compactViewport,
      'is-mobile-open': compactViewport && overlayOpen,
    }"
  >
    <div
      id="lifecycle-navigation-shell"
      ref="navigationShell"
      class="navigation-shell"
      :class="{ 'has-history': showWorkspaceHistory }"
      :role="compactViewport && overlayOpen ? 'dialog' : undefined"
      :aria-modal="compactViewport && overlayOpen ? 'true' : undefined"
      :aria-label="compactViewport && overlayOpen ? '页面导航' : undefined"
      @keydown="handleNavigationKeydown"
    >
      <div class="primary-rail">
        <button
          class="rail-brand"
          type="button"
          title="返回首页"
          aria-label="返回首页"
          @click="router.push('/home')"
        >
          <span class="logo-mark">CW</span>
          <span class="brand-copy"
            ><strong>Customer Work</strong><small>智能体管理平台</small></span
          >
        </button>

        <nav class="rail-nav" aria-label="智能体生命周期导航">
          <div
            v-for="section in navigationSections"
            :key="section.key"
            class="navigation-group"
            :class="{ 'is-open': expandedSectionKey === section.key }"
          >
            <button
              type="button"
              class="rail-item"
              :class="{ 'is-active': selectedSectionKey === section.key }"
              :title="section.label"
              :aria-label="section.label"
              :aria-current="selectedSectionKey === section.key ? 'true' : undefined"
              :aria-controls="section.directPath ? undefined : 'lifecycle-context-menu'"
              :aria-expanded="section.directPath ? undefined : expandedSectionKey === section.key"
              @click="toggleSection(section, $event)"
            >
              <img v-if="section.iconUrl" class="rail-icon" :src="section.iconUrl" alt="" />
              <el-icon v-else class="rail-icon"><component :is="railIcon(section.icon)" /></el-icon>
              <span class="rail-label">{{ section.label }}</span>
              <template v-if="!section.directPath">
                <span class="rail-count" aria-hidden="true">{{ section.itemCount }}</span>
                <el-icon class="rail-chevron" aria-hidden="true"><ArrowDown /></el-icon>
              </template>
            </button>

            <section
              v-if="expandedSectionKey === section.key"
              id="lifecycle-context-menu"
              class="context-pane"
              :class="{ 'is-overlay': isDesktopCollapsed }"
              :aria-label="`${section.title}菜单`"
            >
              <div v-if="isNavigationCompact" class="context-head">
                <strong>{{ section.title }}</strong>
                <el-button
                  text
                  :icon="'Close'"
                  aria-label="关闭上下文菜单"
                  @click="closeOverlay()"
                />
              </div>
              <div class="context-search-wrap">
                <el-input
                  :ref="setContextSearchInput"
                  v-model="contextQuery"
                  class="context-search"
                  :placeholder="section.searchPlaceholder"
                  clearable
                  :aria-label="section.searchPlaceholder"
                >
                  <template #prefix
                    ><el-icon><Search /></el-icon
                  ></template>
                </el-input>
              </div>
              <div class="context-scroll">
                <el-menu
                  v-if="filteredContextNodes.length > 0"
                  class="context-menu"
                  :default-active="activePath"
                  router
                  unique-opened
                >
                  <MenuTree :nodes="filteredContextNodes" />
                </el-menu>
                <el-empty v-else description="没有匹配的入口" :image-size="52" />
              </div>
            </section>
          </div>
        </nav>
      </div>
      <!-- 历史目标始终保留：切换导航分组只改变可见性，不销毁工作区 Teleport 的目标。 -->
      <div
        id="workspace-history-slot"
        v-show="showWorkspaceHistory"
        class="workspace-history-slot"
      />
    </div>
  </el-aside>
  <button
    v-if="isNavigationCompact && overlayOpen"
    type="button"
    class="navigation-backdrop"
    aria-label="关闭上下文菜单"
    @click="closeOverlay()"
  />
</template>

<style scoped>
.layout-aside {
  height: 100%;
  position: relative;
  z-index: 1201;
  flex: 0 0 auto;
  overflow: visible;
  transition: width 180ms ease;
}
.navigation-shell {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: var(--cw-paper);
  border-right: 1px solid var(--cw-line);
}
.primary-rail {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  padding: 0 12px 12px;
}
.rail-brand {
  width: 100%;
  height: 72px;
  flex: 0 0 72px;
  display: flex;
  align-items: center;
  gap: 10px;
  border: 0;
  background: transparent;
  color: var(--cw-text);
  text-align: left;
  cursor: pointer;
  padding: 0 4px;
}
.logo-mark {
  flex: 0 0 32px;
  height: 32px;
  display: grid;
  place-items: center;
  background: var(--cw-cobalt-solid);
  color: var(--cw-on-primary);
  border-radius: 9px;
  font-size: 12px;
  font-weight: 750;
  letter-spacing: -1px;
}
.brand-copy {
  display: grid;
  gap: 4px;
  white-space: nowrap;
}
.brand-copy strong {
  font-size: 14px;
  letter-spacing: -0.3px;
}
.brand-copy small {
  color: var(--cw-text-muted);
  font-size: 11px;
}
.rail-nav {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  gap: 6px;
  overflow-y: auto;
  scrollbar-width: thin;
}
.navigation-group {
  flex: 0 0 auto;
  min-height: 0;
  display: flex;
  flex-direction: column;
}
.navigation-group.is-open {
  flex: 1;
  min-height: 150px;
}
.rail-item {
  display: flex;
  align-items: center;
  gap: 10px;
  min-height: 40px;
  flex: 0 0 40px;
  width: 100%;
  padding: 0 11px;
  border: 1px solid transparent;
  border-radius: 7px;
  background: transparent;
  color: var(--cw-text);
  cursor: pointer;
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  text-align: left;
}
.rail-icon {
  font-size: 17px;
  flex: 0 0 auto;
}
img.rail-icon {
  width: 17px;
  height: 17px;
  object-fit: contain;
}
.rail-label {
  min-width: 0;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}
.rail-count {
  margin-left: auto;
  color: var(--cw-text-muted);
  font-size: 10px;
  font-weight: 400;
  font-variant-numeric: tabular-nums;
}
.rail-chevron {
  font-size: 10px;
  color: var(--cw-text-muted);
}
.rail-item:hover {
  background: var(--el-fill-color-light);
}
.rail-item.is-active {
  color: var(--cw-cobalt);
}
.rail-item[aria-expanded="true"] .rail-chevron {
  transform: rotate(180deg);
}
.context-pane {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  padding: 2px 0 7px 7px;
}
.context-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex: 0 0 auto;
  padding: 4px 6px;
  font-size: 12px;
  color: var(--cw-text-muted);
}
.context-search-wrap {
  flex: 0 0 auto;
  padding: 4px 4px 9px;
}
.context-search :deep(.el-input__wrapper) {
  background: var(--cw-canvas);
  box-shadow: none;
  border: 1px solid var(--cw-line);
  padding: 0 9px;
}
.context-search :deep(.el-input__inner) {
  font-size: 12px;
  height: 30px;
}
.context-scroll {
  flex: 1;
  min-height: 0;
  overflow: auto;
  overscroll-behavior: contain;
  scrollbar-width: thin;
}
.context-menu {
  border: none;
  background: transparent;
  --el-menu-bg-color: transparent;
  --el-menu-text-color: var(--cw-text-muted);
  --el-menu-hover-bg-color: var(--el-fill-color-light);
  --el-menu-active-color: var(--cw-cobalt);
  --el-menu-item-height: 36px;
  --el-menu-sub-item-height: 34px;
}
.context-menu :deep(.el-menu-item),
.context-menu :deep(.el-sub-menu__title) {
  font-size: 12px;
  border-radius: 6px;
  margin-bottom: 2px;
  padding-right: 9px;
}
.context-menu :deep(.el-menu-item.is-active) {
  color: var(--cw-cobalt);
  background: color-mix(in srgb, var(--cw-cobalt) 9%, var(--cw-paper));
  font-weight: 600;
}
.context-menu :deep(.el-menu-item .el-icon),
.context-menu :deep(.el-sub-menu__title .el-icon) {
  font-size: 15px;
  width: 16px;
  margin-right: 7px;
}
.workspace-history-slot {
  flex: 1;
  min-height: min(160px, 30%);
  display: flex;
  flex-direction: column;
  margin: 0 12px;
  border-top: 1px solid var(--cw-line);
}
.has-history .primary-rail {
  flex: 0 1 auto;
}
.has-history .context-scroll {
  max-height: 132px;
}
.has-history .rail-nav {
  flex: 0 1 auto;
}
.is-desktop-collapsed .primary-rail {
  padding: 0 8px;
}
.is-desktop-collapsed .brand-copy,
.is-desktop-collapsed .rail-label,
.is-desktop-collapsed .rail-count,
.is-desktop-collapsed .rail-chevron {
  display: none;
}
.is-desktop-collapsed .rail-brand,
.is-desktop-collapsed .rail-item {
  justify-content: center;
}
.is-desktop-collapsed .rail-item {
  padding: 0;
}
.is-desktop-collapsed .navigation-group {
  flex: 0 0 auto;
}
.context-pane.is-overlay {
  position: fixed;
  inset: 0 auto 0 var(--cw-nav-rail-width);
  width: 240px;
  margin: 0;
  padding: 12px;
  border: 1px solid var(--cw-line);
  background: var(--cw-paper);
  box-shadow: var(--cw-shadow-lg);
}
.navigation-backdrop {
  position: fixed;
  inset: 0;
  z-index: 1200;
  border: 0;
  background: rgb(12 22 40 / 32%);
}
.is-mobile .navigation-shell {
  display: none;
  position: fixed;
  inset: 0 auto 0 0;
  width: min(300px, calc(100vw - 48px));
  box-shadow: var(--cw-shadow-lg);
}
.is-mobile-open .navigation-shell {
  display: flex;
}
@media (prefers-reduced-motion: reduce) {
  .layout-aside {
    transition: none;
  }
}
</style>
