import { onScopeDispose, ref } from 'vue'
import { getAfterSalesSummary } from '@/api/after-sales'
import type { AfterSalesSummary } from '@/types/after-sales'
import { useAuthSubmissionScope } from './useAuthSubmissionScope'

export const AFTER_SALES_POLL_INTERVAL_MS = 30_000

/**
 * 售后待办数量。实时推送只到达坐席所连的那个客服端副本，因此这里用定时读取保证不漏；
 * 页面不可见时不发请求，重新可见立即补读一次。
 */
export function useAfterSalesSummary(onIncreased: (kinds: (keyof AfterSalesSummary)[]) => void) {
  const summary = ref<AfterSalesSummary | null>(null)
  const failed = ref(false)
  const captureSubmission = useAuthSubmissionScope()
  let latest = 0

  async function refresh() {
    const request = ++latest
    const isCurrentIdentity = captureSubmission()
    const isCurrent = () => isCurrentIdentity() && request === latest
    try {
      const next = await getAfterSalesSummary()
      if (!isCurrent()) return
      const previous = summary.value
      summary.value = next
      failed.value = false
      if (!previous) return
      const increased = (Object.keys(next) as (keyof AfterSalesSummary)[]).filter((key) => next[key] > previous[key])
      if (increased.length) onIncreased(increased)
    } catch {
      if (isCurrent()) failed.value = true
    }
  }

  function refreshWhenVisible() {
    if (!document.hidden) void refresh()
  }

  const timer = setInterval(refreshWhenVisible, AFTER_SALES_POLL_INTERVAL_MS)
  document.addEventListener('visibilitychange', refreshWhenVisible)
  onScopeDispose(() => {
    latest += 1
    clearInterval(timer)
    document.removeEventListener('visibilitychange', refreshWhenVisible)
  })

  return { summary, failed, refresh }
}
