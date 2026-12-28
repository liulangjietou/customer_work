import { describe, expect, it, vi } from 'vitest'
import { sftp } from '@/api/sftp'
import { CHUNK_SIZE, download, singleDownload } from './downloads'

vi.mock('@/api/sftp', () => ({ sftp: { download: vi.fn() } }))

const source = { connectionId: 5, path: '/data.txt' }
const local = () => {
  const stream = { write: vi.fn(), close: vi.fn(), abort: vi.fn().mockResolvedValue(undefined) }
  const file = { kind: 'file', createWritable: vi.fn().mockResolvedValue(stream) } as unknown as FileSystemFileHandle
  return { stream, file }
}

describe('流式下载', () => {
  it('逐片写入，断线后仅续传剩余字节，关闭流前校验大小与修改时间', async () => {
    const { file, stream } = local()
    const total = CHUNK_SIZE + 4
    const job = download(source, 'data.txt', total, 500, file)
    const signal = new AbortController().signal
    const progress = vi.fn()
    const first = new Blob([new Uint8Array(CHUNK_SIZE)])
    const last = new Blob(['tail'])
    const read = vi
      .mocked(sftp.download)
      .mockReset()
      .mockResolvedValueOnce(first)
      .mockRejectedValueOnce(new Error('network'))
      .mockResolvedValueOnce(last)
    await expect(job.run(signal, progress)).rejects.toThrow('network')
    expect(stream.write).toHaveBeenCalledWith(first)
    expect(stream.close).not.toHaveBeenCalled()
    await job.run(signal, progress)
    expect(file.createWritable).toHaveBeenCalledOnce()
    expect(read.mock.calls.map(([params]) => params.offset)).toEqual([0, CHUNK_SIZE, CHUNK_SIZE])
    expect(read).toHaveBeenLastCalledWith(
      { ...source, expectedSize: total, expectedModifiedAt: 500, offset: CHUNK_SIZE, length: 4 },
      signal,
    )
    expect(stream.write).toHaveBeenLastCalledWith(last)
    expect(stream.close).toHaveBeenCalledOnce()
    expect(progress).toHaveBeenLastCalledWith(total)
  })

  it('长度不足的响应不会提交本地文件，移除任务会释放流', async () => {
    const { file, stream } = local()
    const job = download(source, 'data.txt', 10, 501, file)
    vi.mocked(sftp.download)
      .mockReset()
      .mockResolvedValue(new Blob(['short']))
    await expect(job.run(new AbortController().signal, vi.fn())).rejects.toThrow('分片长度')
    expect(stream.write).not.toHaveBeenCalled()
    expect(stream.close).not.toHaveBeenCalled()
    await job.cleanup!()
    expect(stream.abort).toHaveBeenCalledOnce()
  })

  it('批量下载不覆盖本地同名文件，也不会先下载完整内容', async () => {
    const { file } = local()
    const directory = {
      kind: 'directory',
      getFileHandle: vi.fn().mockResolvedValue(file),
    } as unknown as FileSystemDirectoryHandle
    const job = download(source, 'data.txt', 10, 502, directory)
    vi.mocked(sftp.download).mockReset()
    await expect(job.run(new AbortController().signal, vi.fn())).rejects.toThrow('已存在')
    expect(file.createWritable).not.toHaveBeenCalled()
    expect(sftp.download).not.toHaveBeenCalled()
  })

  it('单个 100 MiB 文件在准备任务时就请求保存位置，小文件不弹出选择器', async () => {
    const { file } = local()
    const picker = vi.fn().mockResolvedValue(file)
    vi.stubGlobal('window', { showSaveFilePicker: picker })
    try {
      await singleDownload(source, 'small', 128)
      expect(picker).not.toHaveBeenCalled()
      await singleDownload(source, 'large', 100 * 1024 * 1024)
      expect(picker).toHaveBeenCalledWith({ suggestedName: 'large' })
    } finally {
      vi.unstubAllGlobals()
    }
  })
})
