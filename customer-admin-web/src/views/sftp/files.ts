import type { Connection, Entry, Permission } from '@/api/sftp'

export const permissions: Record<Permission, string> = {
  READ: '查看',
  EDIT: '编辑',
  UPLOAD: '上传',
  DOWNLOAD: '下载',
  DELETE: '删除',
  MANAGE: '管理（全部）',
}

export function can(connection: Connection, permission: Permission) {
  return connection.owner || connection.permissions.includes('MANAGE') || connection.permissions.includes(permission)
}

export function bytes(value: number) {
  if (value < 1024) return value + ' B'
  const n = Math.min(4, Math.floor(Math.log(value) / Math.log(1024)))
  return (value / 1024 ** n).toFixed(1) + ' ' + ['B', 'KB', 'MB', 'GB', 'TB'][n]
}

export function timestamp(value: number | string) {
  return typeof value === 'number'
    ? new Date(value).toLocaleString('sv-SE', { timeZone: 'Asia/Shanghai' })
    : value.replace('T', ' ').slice(0, 19)
}

export const pathName = (path: string) => path.split('/').pop() || '/'
export const parent = (path: string) => path.slice(0, path.lastIndexOf('/')) || '/'
export const join = (path: string, name: string) => path.replace(/\/$/, '') + '/' + name
export const validName = (name: string) =>
  !!name.trim() &&
  name !== '.' &&
  name !== '..' &&
  !/[\x00-\x1f\x7f-\x9f/\\*?]/.test(name) &&
  !name.toLowerCase().startsWith('.cw-sftp-')

export function folderPath(path: string) {
  const result = path.replace(/\/$/, '') || (path === '/' ? '/' : '')
  if (
    !path.startsWith('/') ||
    path.includes('//') ||
    (result !== '/' && !result.slice(1).split('/').every(validName))
  ) {
    throw new Error('请输入完整目录路径，不能包含点目录、通配符或保留名称')
  }
  return result
}
export const extension = (name: string) => (name.includes('.') ? name.split('.').pop()!.toLowerCase() : '')

export function datePath(template: string, iso: string) {
  const [year, month, day] = iso.split('-')
  return (
    template
      .replaceAll('{yyyyMMdd}', year + month + day)
      .replaceAll('{yyyy-MM-dd}', iso)
      .replaceAll('{yyyy}', year!)
      .replaceAll('{MM}', month!)
      .replaceAll('{dd}', day!)
      .replace(/\/+$/, '') || '/'
  )
}

export function dateAgo(days: number) {
  const date = new Date()
  date.setDate(date.getDate() - days)
  return date.toLocaleDateString('sv-SE', { timeZone: 'Asia/Shanghai' })
}

export function renamed(entry: Entry, pattern: string, index: number) {
  const pos = entry.directory ? -1 : entry.name.lastIndexOf('.')
  const base = pos > 0 ? entry.name.slice(0, pos) : entry.name
  const suffix = pos > 0 ? entry.name.slice(pos) : ''
  return pattern.replace(/\{(name|ext|n)\}/g, (_, key) =>
    key === 'name' ? base : key === 'ext' ? suffix : String(index + 1),
  )
}
