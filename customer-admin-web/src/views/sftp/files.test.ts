import { describe, expect, it, vi } from 'vitest'
import { can, datePath, folderPath, join, parent, renamed, validName } from './files'
import type { Connection, Entry } from '@/api/sftp'
import { sftp } from '@/api/sftp'
import { children, upload, uploads } from './transfers'

vi.mock('@/api/request', () => ({ getRequestErrorMessage: () => '测试错误' }))
vi.mock('@/api/sftp', () => ({
  sftp: { status: vi.fn(), upload: vi.fn(), list: vi.fn(), cancel: vi.fn() },
}))

const root = { connectionId: 42, path: '/' }
describe('远程文件路径与权限', () => {
  it('保留中文、空格和前导零，标准化根目录和日期模板', () => {
    expect(join(folderPath('/'), '账单 001.csv')).toBe('/账单 001.csv')
    expect(folderPath('/账单/')).toBe('/账单')
    expect(parent('/file')).toBe('/')
    expect(datePath('/daily/{yyyyMMdd}/', '2026-01-02')).toBe('/daily/20260102')
    expect(datePath('/{yyyy}/{MM}/{dd}/', '2026-01-02')).toBe('/2026/01/02')
    expect(datePath('/{yyyy-MM-dd}/', '2026-01-02')).toBe('/2026-01-02')
    for (const item of ['..', '.', '.cw-sftp-f', '*', 'a?', 'a/b', 'a\\b', 'a\n']) expect(validName(item)).toBe(false)
    for (const path of ['//', 'test', '/a/../b', '/a/.cw-sftp-b']) expect(() => folderPath(path)).toThrow()
  })
  it('批量重命名区分目录、隐藏文件与扩展名', () => {
    const pattern = '{name}_{n}{ext}'
    expect(renamed({ name: 'a.b.csv' } as Entry, pattern, 1)).toBe('a.b_2.csv')
    expect(renamed({ name: '.env' } as Entry, pattern, 0)).toBe('.env_1')
    expect(renamed({ name: 'a.b', directory: true } as Entry, pattern, 0)).toBe('a.b_1')
  })
  it('只读连接不暴露写入口，管理授权包含全部权限', () => {
    expect(can({ permissions: ['READ'] } as Connection, 'UPLOAD')).toBe(false)
    expect(can({ permissions: ['MANAGE'] } as Connection, 'EDIT')).toBe(true)
  })
})

describe('文件传输', () => {
  it('多页读取包含隐藏文件，仅第一页刷新目录快照', async () => {
    const signal = new AbortController().signal
    vi.mocked(sftp.list)
      .mockResolvedValueOnce({ entries: [{ name: 'a' } as Entry], total: 2 })
      .mockResolvedValueOnce({ entries: [{ name: '.b' } as Entry], total: 2 })
    const entries = []
    for await (const item of children(root, signal)) entries.push(item.name)
    expect(entries).toEqual(['a', '.b'])
    expect(vi.mocked(sftp.list).mock.calls.map(([query]) => [query.hidden, query.page, query.refresh])).toEqual([
      [true, 1, true],
      [true, 2, false],
    ])
  })
  it('目录只创建一次且父目录在文件之前', () => {
    const files = ['a', 'b'].map((name) => ({ name, webkitRelativePath: 'data/x/' + name, size: 3 }) as File)
    expect(uploads(root, files, 'skip').map((job) => job.title)).toEqual([
      '创建目录 /data',
      '创建目录 /data/x',
      '上传 /data/x/a',
      '上传 /data/x/b',
    ])
  })
  it('网络失败后从服务器确认的偏移重试，所有请求共用任务标识', async () => {
    const signal = new AbortController().signal
    const bytes = 4 * 1024 * 1024
    const target = { ...root, path: '/test.txt' }
    const job = upload(target, new File([new Uint8Array(bytes + 5)], 'test.txt'), 'rename')
    const progress = vi.fn()
    vi.mocked(sftp.upload)
      .mockResolvedValueOnce({ offset: bytes, path: target.path, done: false })
      .mockRejectedValueOnce(new Error('network error'))
      .mockResolvedValueOnce({ offset: bytes + 5, path: target.path, done: true })
    vi.mocked(sftp.status).mockResolvedValueOnce(bytes)
    await expect(job.run(signal, progress)).rejects.toThrow('network error')
    await job.run(signal, progress)
    const calls = vi.mocked(sftp.upload).mock.calls.map(([form]) => form)
    expect(calls.map((form) => form.get('offset'))).toEqual(['0', String(bytes), String(bytes)])
    expect(new Set(calls.map((form) => form.get('uploadId'))).size).toBe(1)
    expect(calls.map((form) => (form.get('file') as File).size)).toEqual([bytes, 5, 5])
    expect(progress).toHaveBeenLastCalledWith(bytes + 5)
  })
})

describe('格式化预览', () => {
  it('保留长订单号、重复键、转义及原始数值精度', async () => {
    const { formatJson } = await import('./formatted')
    const result = formatJson('{"订单":9007199254740999,"订单":"a,b{c}","value":10.00}')
    expect(result).toContain('9007199254740999')
    expect(result.match(/"订单"/g)).toHaveLength(2)
    expect(result).toContain('10.00')
    expect(result).toContain('"a,b{c}"')
    expect(() => formatJson('[1,]')).toThrow('JSON')
  })
})
