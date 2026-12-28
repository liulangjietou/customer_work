import { computed, onScopeDispose, reactive, ref } from 'vue'
import { sftp, type Address, type Conflict, type Entry, type Transfer } from '@/api/sftp'
import { getRequestErrorMessage } from '@/api/request'
import { generateUuid } from '@/utils/uuid'
import { join } from './files'
import { download, CHUNK_SIZE } from './downloads'

type Progress = (done: number) => void
type Work = (signal: AbortSignal, progress: Progress) => Promise<void | string>
export interface Job {
  title: string
  size: number
  run: Work
  cleanup?: () => Promise<void>
  dispose?: () => Promise<void>
  result?: string
}
export interface Task extends Job {
  state: '等待' | '传输中' | '已完成' | '失败' | '已中止' | '已跳过'
  progress: number
  speed: number
  reason: string
}

/** 同一批次按顺序执行，目录先建后传。中断时保留闭包里的分片位置，重试只传剩余部分。 */
export function useQueue(refresh: () => void) {
  const tasks = ref<Task[]>([])
  const working = ref(false)
  const pending = computed(() => tasks.value.filter((t) => t.state === '等待' || t.state === '传输中').length)
  const expanded = ref(false)
  let controller: AbortController | undefined
  let disposed = false
  onScopeDispose(() => {
    disposed = true
    controller?.abort()
    tasks.value.forEach((task) => void task.dispose?.())
  })
  async function run() {
    if (working.value || disposed) return
    working.value = true
    while (!disposed) {
      const current = tasks.value.find((t) => t.state === '等待')
      if (!current) break
      current.state = '传输中'
      current.reason = ''
      const start = performance.now()
      const startBytes = current.progress
      controller = new AbortController()
      const signal = controller.signal
      try {
        const result = await current.run(signal, (done) => {
          current.progress = done
          current.speed = (Math.max(0, done - startBytes) * 1000) / Math.max(1, performance.now() - start)
        })
        current.state = result === 'skip' ? '已跳过' : '已完成'
        current.result = result && result !== 'skip' ? result : undefined
        current.progress = current.size
        // 释放已传文件、下载分片和本地目录句柄。
        current.run = async () => {}
        current.cleanup = undefined
        current.dispose = undefined
      } catch (e) {
        current.state = signal.aborted ? '已中止' : '失败'
        current.reason = signal.aborted ? '重试前请确认远端状态' : getRequestErrorMessage(e, '传输失败')
        expanded.value = true
      }
    }
    working.value = false
    if (!disposed) refresh()
  }
  function add(jobs: Job[]) {
    if (disposed || !jobs.length) return
    tasks.value.push(
      ...jobs.map((job) => reactive<Task>({ ...job, state: '等待', progress: 0, speed: 0, reason: '' })),
    )
    expanded.value = true
    void run()
  }
  function cancel(task: Task) {
    if (task.state === '传输中') controller?.abort()
    if (task.state === '等待') task.state = '已中止'
  }
  function retry(task: Task) {
    task.state = '等待'
    void run()
  }
  return reactive({ tasks, expanded, working, pending, add, cancel, retry })
}

export function upload(destination: Address, file: File, conflict: Conflict): Job {
  const uploadId = generateUuid().replaceAll('-', '')
  let started = false
  return {
    title: '上传 ' + destination.path,
    size: file.size,
    cleanup: async () => {
      if (started) await sftp.cancel({ ...destination, uploadId })
    },
    async run(signal, progress) {
      let offset = started ? await sftp.status({ ...destination, uploadId }, signal) : 0
      started = true
      progress(offset)
      while (true) {
        signal.throwIfAborted()
        const data = new FormData()
        const fields = { ...destination, uploadId, offset, total: file.size, conflict }
        for (const [key, value] of Object.entries(fields)) data.append(key, String(value))
        data.append('file', file.slice(offset, offset + CHUNK_SIZE), file.name)
        const response = await sftp.upload(data, signal)
        progress(response.offset)
        if (response.done)
          return !response.path ? 'skip' : response.path === destination.path ? undefined : response.path
        if (response.offset <= offset || response.offset > file.size) throw new Error('远端返回了无效的分片位置')
        offset = response.offset
      }
    },
  }
}

export function transfer(data: Transfer, size: number): Job {
  return {
    title: (data.move ? '移动 ' : '复制 ') + data.path + ' → ' + data.target,
    size,
    async run(signal) {
      const path = await sftp.transfer(data, signal)
      return !path ? 'skip' : path === data.target ? undefined : path
    },
  }
}

export const mkdir = (destination: Address): Job => ({
  title: '创建目录 ' + destination.path,
  size: 0,
  run: (signal) => sftp.change({ ...destination, action: 'mkdir' }, signal),
})

/** 分页读取完整目录，包含隐藏项，防止把当前页误认为目录全量。 */
export async function* children(location: Address, signal: AbortSignal) {
  let count = 0
  for (let page = 1; ; page++) {
    signal.throwIfAborted()
    const { entries, total } = await sftp.list(
      { ...location, page, pageSize: 100, hidden: true, refresh: page === 1 },
      signal,
    )
    for (const entry of entries) yield entry
    count += entries.length
    if (count >= total) break
    if (!entries.length) throw new Error('远端目录已发生变化，请重试')
  }
}

export async function folderDownloads(connectionId: number, entries: Entry[], signal: AbortSignal) {
  const picker = (
    window as Window & { showDirectoryPicker?: (opts: { mode: 'readwrite' }) => Promise<FileSystemDirectoryHandle> }
  ).showDirectoryPicker
  if (!picker) throw new Error('文件夹下载需要在 HTTPS 或 localhost 下使用 Chrome 或 Edge')
  const directory = await picker.call(window, { mode: 'readwrite' })
  const jobs: Job[] = []
  async function walk(entry: Entry, parent: FileSystemDirectoryHandle) {
    signal.throwIfAborted()
    const address = { connectionId, path: entry.path }
    if (!entry.directory) jobs.push(download(address, entry.name, entry.size, entry.modifiedAt, parent))
    else {
      const local = await parent.getDirectoryHandle(entry.name, { create: true })
      for await (const child of children(address, signal)) await walk(child, local)
    }
  }
  for (const entry of entries) await walk(entry, directory)
  return jobs
}

export function uploads(folder: Address, files: File[], conflict: Conflict) {
  const jobs: Job[] = []
  const dirs = new Set<string>()
  for (const file of files) {
    const path = file.webkitRelativePath || file.name
    let prefix = folder.path
    for (const name of path.split('/').slice(0, -1)) {
      prefix = join(prefix, name)
      if (!dirs.has(prefix)) jobs.push(mkdir({ ...folder, path: prefix }))
      dirs.add(prefix)
    }
    jobs.push(upload({ ...folder, path: join(folder.path, path) }, file, conflict))
  }
  return jobs
}
