import { request, requestBlob } from './request'

export type Permission = 'READ' | 'EDIT' | 'UPLOAD' | 'DOWNLOAD' | 'DELETE' | 'MANAGE'
export type DateMode = 'MODIFIED' | 'FILENAME' | 'DIRECTORY'
export interface Allowlist {
  enabled: boolean
  hosts: string[]
  revision: number
}
export interface Grant {
  type: 'USER' | 'ROLE'
  subjectId: number
  permissions: Permission[]
}
export interface Connection {
  id: number
  name: string
  groupName: string
  remark: string
  host: string
  port: number
  username: string
  authType: 'PASSWORD' | 'RSA'
  fingerprint: string
  rootPath: string
  connectTimeoutMs: number
  readTimeoutMs: number
  dateMode: DateMode
  dateTemplate: string
  owner: boolean
  permissions: Permission[]
  grants: Grant[]
}
export type Draft = Omit<Connection, 'id' | 'owner' | 'permissions'> & {
  password?: string
  privateKey?: string
  passphrase?: string
}
export interface Subject {
  id: number
  label: string
}
export interface LogEntry {
  id: number
  userId: number
  action: string
  path: string
  success: boolean
  createdAt: string
}
export interface Address {
  connectionId: number
  path: string
}
export interface Location extends Address {
  id: number
}
export interface Locations {
  bookmarks: Location[]
  recent: Location[]
}
export interface Entry {
  path: string
  name: string
  directory: boolean
  size: number
  modifiedAt: number
  permissions: string
  uid: number
  gid: number
}
export interface Query extends Address {
  page: number
  pageSize: number
  name?: string
  extension?: string
  minSize?: number
  maxSize?: number
  dateMode?: DateMode
  from?: string
  to?: string
  sort?: 'name' | 'size' | 'modifiedAt' | 'type'
  descending?: boolean
  hidden?: boolean
  refresh?: boolean
}
export interface FileRef extends Address {
  versionId?: number
}
export interface Preview {
  kind: 'text' | 'excel' | 'image' | 'pdf' | 'binary'
  size: number
  modifiedAt: number
  offset: number
  nextOffset: number
  charset: string
  text: string
  revision: string
  editable: boolean
  sheets: string[]
  rows: string[][]
  more: boolean
}
export interface Version {
  id: number
  publishStatus?: 'SAVED' | 'UNCERTAIN'
  versionNo: number
  sizeBytes: number
  digest: string
  username: string
  remark: string
  createdAt: string
}
export type Conflict = 'skip' | 'overwrite' | 'rename'
export type Change = Address & { action: 'mkdir' | 'delete' | 'rename' | 'chmod'; target?: string; mode?: string }
export type Transfer = Address & { targetConnectionId: number; target: string; move: boolean; conflict: Conflict }

const prefix = '/sftp'
const transferTimeout = 30 * 60 * 1000
function get<T>(url: string, params?: object, signal?: AbortSignal) {
  return request<T>({ url: prefix + url, params, signal, timeout: 90_000, suppressErrorMessage: true })
}
function send<T>(url: string, data?: unknown, method = 'post', signal?: AbortSignal) {
  return request<T>({ url: prefix + url, method, data, signal, timeout: transferTimeout, suppressErrorMessage: true })
}

export const sftp = {
  allowlist: () => get<Allowlist>('/allowlist'),
  saveAllowlist: (data: Allowlist) => send<Allowlist>('/allowlist', data, 'put'),
  connections: () => get<Connection[]>('/connections'),
  subjects: () => get<{ users: Subject[]; roles: Subject[] }>('/subjects'),
  saveConnection: (data: Draft, id?: number) =>
    id ? send<Connection>(`/connections/${id}`, data, 'put') : send<Connection>('/connections', data),
  saveGrants: (id: number, grants: Grant[]) => send<void>(`/connections/${id}/grants`, grants, 'put'),
  removeConnection: (id: number) => send<void>(`/connections/${id}`, undefined, 'delete'),
  fingerprint: (host: string, port: number) => send<string>('/connections/fingerprint', { host, port }),
  test: (data: Draft & { id?: number }) => send<void>('/connections/test', data),
  locations: () => get<Locations>('/locations'),
  bookmark: (data: Address) => send<void>('/bookmarks', data),
  unbookmark: (id: number) => send<void>(`/bookmarks/${id}`, undefined, 'delete'),
  logs: (id: number) => get<LogEntry[]>(`/connections/${id}/logs`),
  list: (params: Query, signal?: AbortSignal) => get<{ entries: Entry[]; total: number }>('/list', params, signal),
  change: (data: Change, signal?: AbortSignal) => send<void>('/action', data, 'post', signal),
  preview: (
    params: FileRef & { offset?: number; seek?: boolean; charset?: string; sheet?: number; row?: number },
    signal?: AbortSignal,
  ) => get<Preview>('/preview', params, signal),
  media: (params: FileRef, signal: AbortSignal) => binary('/media', params, signal),
  versions: (params: Address) => get<Version[]>('/versions', params),
  save: (
    data: Address & {
      text: string
      charset: string
      revision: string
      remark: string
      offset?: number
      nextOffset?: number
      expectedSize?: number
      expectedModifiedAt?: number
    },
  ) => send<Preview>('/save', data),
  restore: (data: FileRef & { remark: string }) => send<Preview>('/restore', data),
  transfer: (data: Transfer, signal: AbortSignal) => send<string | null>('/transfer', data, 'post', signal),
  download: (
    params: FileRef & { offset: number; length: number; expectedSize: number; expectedModifiedAt?: number },
    signal: AbortSignal,
  ) => binary('/download', params, signal),
  cancel: (data: Address & { uploadId: string }) => send<void>('/upload/cancel', data),
  status: (params: Address & { uploadId: string }, signal: AbortSignal) =>
    get<number>('/upload/status', params, signal),
  upload: (data: FormData, signal: AbortSignal) =>
    send<{ offset: number; path: string | null; done: boolean }>('/upload', data, 'post', signal),
}

async function binary(path: string, params: object, signal: AbortSignal) {
  const blob = await requestBlob({ url: prefix + path, params, signal, timeout: transferTimeout })
  if (blob.type.includes('application/json')) throw JSON.parse(await blob.text())
  return blob
}
