// Client for the community store API (docs/community-store.md §4).
import { chmod, mkdir, readdir, readFile, stat, writeFile } from 'node:fs/promises'
import os from 'node:os'
import path from 'node:path'
import { zipSync } from 'fflate'

export const DEFAULT_STORE = 'https://store.omb.touchtech.club'
export const storeUrl = (): string => (process.env.FACEKIT_STORE_URL || DEFAULT_STORE).replace(/\/+$/, '')

const MAX_SOURCE_BYTES = 20 * 1024 * 1024

export const TOKEN_ENV = 'OMB_PUBLISHER_TOKEN'

export interface Credentials { token: string; publisherId?: string; savedAt?: string }
type CredentialFile = { stores: Record<string, Credentials> }

export function credentialsPath(): string {
  const base = process.env.XDG_CONFIG_HOME || path.join(os.homedir(), '.config')
  return path.join(base, 'openmemeband', 'facekit', 'credentials.json')
}

async function readCredentialFile(): Promise<CredentialFile> {
  try {
    const parsed = JSON.parse(await readFile(credentialsPath(), 'utf8')) as CredentialFile
    return parsed.stores ? parsed : { stores: {} }
  } catch {
    return { stores: {} }
  }
}

/** The token from OMB_PUBLISHER_TOKEN, else the one saved for this store. */
export async function loadCredentials(base = storeUrl()): Promise<Credentials | undefined> {
  const fromEnv = process.env[TOKEN_ENV]?.trim()
  if (fromEnv) return { token: fromEnv }
  return (await readCredentialFile()).stores[base]
}

export const claimUrl = (token: string, base = storeUrl()): string => `${base}/claim#token=${token}`

export async function saveCredentials(creds: Credentials, base = storeUrl()): Promise<void> {
  const file = await readCredentialFile()
  file.stores[base] = creds
  const p = credentialsPath()
  await mkdir(path.dirname(p), { recursive: true, mode: 0o700 })
  await writeFile(p, `${JSON.stringify(file, null, 2)}\n`, { mode: 0o600 })
  await chmod(p, 0o600)
}

export class StoreError extends Error {
  readonly status: number
  readonly code?: string
  constructor(message: string, status: number, code?: string) {
    super(message)
    this.status = status
    this.code = code
  }
}

export async function api<T>(method: string, route: string, options: { token?: string; json?: unknown; form?: FormData } = {}): Promise<T> {
  const headers: Record<string, string> = { accept: 'application/json', 'user-agent': 'facekit' }
  if (options.token) headers.authorization = `Bearer ${options.token}`
  let body: BodyInit | undefined
  if (options.json !== undefined) { headers['content-type'] = 'application/json'; body = JSON.stringify(options.json) }
  if (options.form) body = options.form
  let res: Response
  try {
    res = await fetch(`${storeUrl()}${route}`, { method, headers, body })
  } catch (error) {
    throw new StoreError(`Couldn't reach the store at ${storeUrl()}: ${(error as Error).message}`, 0)
  }
  const text = await res.text()
  let data: unknown = undefined
  try { data = text ? JSON.parse(text) : undefined } catch { /* not JSON */ }
  if (!res.ok) {
    const err = data as { error?: string; message?: string } | undefined
    throw new StoreError(err?.message || err?.error || `${res.status} ${res.statusText}`, res.status, err?.error)
  }
  return data as T
}

/** Zips what the store needs to rebuild the face: face.json, the HTML files and assets/. */
export async function zipSource(dir: string): Promise<Uint8Array> {
  const files: Record<string, Uint8Array> = {}
  let total = 0
  const add = async (rel: string) => {
    const data = new Uint8Array(await readFile(path.join(dir, rel)))
    total += data.length
    files[rel.split(path.sep).join('/')] = data
  }
  for (const name of ['face.json', 'main.html', 'aod.html']) {
    try { await stat(path.join(dir, name)); await add(name) } catch { /* optional */ }
  }
  const walk = async (rel: string): Promise<void> => {
    for (const entry of await readdir(path.join(dir, rel), { withFileTypes: true })) {
      if (entry.name.startsWith('.')) continue
      const child = path.join(rel, entry.name)
      if (entry.isDirectory()) await walk(child)
      else if (entry.isFile()) await add(child)
    }
  }
  try { await walk('assets') } catch { /* no assets */ }
  if (total > MAX_SOURCE_BYTES) throw new StoreError(`The source is ${(total / 1024 / 1024).toFixed(1)} MB; the store takes up to ${MAX_SOURCE_BYTES / 1024 / 1024} MB. Remove unused assets.`, 0)
  // Fixed timestamps keep the zip identical for identical sources.
  const opts = { mtime: new Date('2026-01-01T00:00:00Z') }
  return zipSync(Object.fromEntries(Object.entries(files).sort(([a], [b]) => a.localeCompare(b)).map(([k, v]) => [k, [v, opts]])), { level: 9 })
}

export interface VersionStatus {
  id?: string
  status: string
  slug?: string
  version?: string
  bandId?: string
  moderation?: Record<string, unknown> | null
  /** Why a version failed or was rejected. */
  reason?: string | null
  buildError?: string | null
  reviewNote?: string | null
  warnings?: string[]
  files?: { face?: string | null; previews?: (string | null)[]; aodPreview?: string | null; sheet?: string | null; buildLog?: string | null }
  [key: string]: unknown
}

export const FINAL_STATUSES = new Set(['live', 'review', 'rejected', 'failed'])
