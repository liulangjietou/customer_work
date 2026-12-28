import { sftp, type FileRef } from '@/api/sftp'
import type { Job } from './transfers'

export const CHUNK_SIZE = 4 * 1024 * 1024
const STREAM_THRESHOLD = 100 * 1024 * 1024

type SavePicker = (opts: { suggestedName: string }) => Promise<FileSystemFileHandle>

async function newLocalFile(directory: FileSystemDirectoryHandle, name: string, signal: AbortSignal) {
  // 文件夹批量写入没有逐文件覆盖确认，因此已存在的目标必须失败。
  try {
    await directory.getFileHandle(name)
    throw new Error('本地文件已存在，请先移走同名文件')
  } catch (e) {
    if (!(e instanceof DOMException && e.name === 'NotFoundError')) throw e
  }
  signal.throwIfAborted()
  return directory.getFileHandle(name, { create: true })
}

/** 必须在点击时申请保存位置，排到任务队首才弹窗会丢失浏览器的用户手势。 */
export async function singleDownload(source: FileRef, filename: string, size: number, modifiedAt?: number) {
  const picker = (window as Window & { showSaveFilePicker?: SavePicker }).showSaveFilePicker
  const target =
    size >= STREAM_THRESHOLD && picker ? await picker.call(window, { suggestedName: filename }) : undefined
  return download(source, filename, size, modifiedAt, target)
}

/** 有本地句柄时逐片写入临时流，全部完成才 close 提交。网络错误保留流和偏移供本页续传。 */
export function download(
  source: FileRef,
  filename: string,
  size: number,
  modifiedAt?: number,
  target?: FileSystemFileHandle | FileSystemDirectoryHandle,
): Job {
  let offset = 0
  let stream: FileSystemWritableFileStream | undefined
  let file: FileSystemFileHandle | undefined
  const parts: Blob[] = []
  async function cleanup() {
    await stream?.abort().catch(() => {})
    stream = undefined
    parts.length = offset = 0
  }
  return {
    title: '下载 ' + filename,
    size,
    cleanup,
    dispose: cleanup,
    async run(signal, progress) {
      signal.throwIfAborted()
      if (target && !stream) {
        file ??= target.kind === 'directory' ? await newLocalFile(target, filename, signal) : target
        signal.throwIfAborted()
        const options = { keepExistingData: false, mode: 'exclusive' }
        stream = await file.createWritable(options)
        if (signal.aborted) {
          await cleanup()
          signal.throwIfAborted()
        }
      }
      do {
        signal.throwIfAborted()
        const length = Math.min(CHUNK_SIZE, size - offset)
        const blob = await sftp.download(
          { ...source, offset, length: length || CHUNK_SIZE, expectedSize: size, expectedModifiedAt: modifiedAt },
          signal,
        )
        signal.throwIfAborted()
        if (blob.size !== length) throw new Error('下载分片长度不符，请刷新后重新下载')
        if (stream) {
          try {
            await stream.write(blob)
          } catch (e) {
            await cleanup()
            throw e
          }
        } else parts.push(blob)
        offset += length
        progress(offset)
      } while (offset < size)
      signal.throwIfAborted()
      if (stream) {
        try {
          await stream.close()
        } catch (e) {
          await cleanup()
          throw e
        }
        stream = undefined
      } else {
        const anchor = document.createElement('a')
        anchor.href = URL.createObjectURL(new Blob(parts))
        anchor.download = filename
        anchor.click()
        setTimeout(() => URL.revokeObjectURL(anchor.href), 30_000)
      }
    },
  }
}
