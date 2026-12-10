// The publish client against a stand-in store (docs/community-store.md §4): no network, no Chromium.
import { execFile } from 'node:child_process'
import { cp, mkdtemp, readFile, rm, stat } from 'node:fs/promises'
import { createServer, type IncomingMessage, type Server } from 'node:http'
import type { AddressInfo } from 'node:net'
import os from 'node:os'
import path from 'node:path'
import { promisify } from 'node:util'
import { unzipSync } from 'fflate'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'

const ROOT = path.resolve(import.meta.dirname, '..')
const run = promisify(execFile)

interface Hit { method: string; url: string; auth?: string; body: Buffer; type?: string }

describe('facekit publish', () => {
  let server: Server
  let base: string
  let tmp: string
  const hits: Hit[] = []
  const token = 'omb_pub_first_token_0123456789'
  const other = 'omb_pub_env_token_0123456789abc'

  beforeAll(async () => {
    tmp = await mkdtemp(path.join(os.tmpdir(), 'facekit-store-'))
    await cp(path.join(ROOT, 'templates/basic'), path.join(tmp, 'face'), { recursive: true })
    server = createServer(async (req: IncomingMessage, res) => {
      const chunks: Buffer[] = []
      for await (const c of req) chunks.push(c as Buffer)
      hits.push({ method: req.method!, url: req.url!, auth: req.headers.authorization, body: Buffer.concat(chunks), type: req.headers['content-type'] })
      const send = (status: number, body: unknown) => { res.writeHead(status, { 'content-type': 'application/json' }); res.end(JSON.stringify(body)) }
      const auth = req.headers.authorization
      if (req.method === 'POST' && req.url === '/v1/faces') {
        if (!auth) return send(201, { slug: 'my-face', versionId: 'ver_1', status: 'queued', publisherId: 'pub_anon', token })
        return send(401, { error: 'unauthorized', message: 'That publisher token is not valid.' })
      }
      if (auth !== `Bearer ${token}` && auth !== `Bearer ${other}`) return send(401, { error: 'unauthorized', message: 'Bad token' })
      if (req.method === 'POST' && req.url === '/v1/faces/my-face/versions') return send(201, { slug: 'my-face', versionId: 'ver_2', status: 'queued', publisherId: 'pub_anon', token: null })
      if (req.method === 'GET' && req.url === '/v1/versions/ver_1') return send(200, { id: 'ver_1', status: 'live', version: '1.0.0', bandId: '712345678' })
      if (req.method === 'GET' && req.url === '/v1/me') return send(200, { id: 'pub_anon', name: 'Anonymous 3fa2c1', anonymous: true, faces: [{ slug: 'my-face', name: 'My Face', versions: [{ version: '1.0.0', status: 'live' }] }] })
      return send(404, { error: 'not_found', message: 'nope' })
    })
    await new Promise<void>((r) => server.listen(0, '127.0.0.1', r))
    base = `http://127.0.0.1:${(server.address() as AddressInfo).port}`
  })
  afterAll(async () => {
    server?.close()
    if (tmp) await rm(tmp, { recursive: true, force: true })
  })

  const cli = (args: string[], env: Record<string, string> = {}) => run(process.execPath, [path.join(ROOT, 'src/cli.ts'), ...args], {
    env: { ...process.env, OMB_PUBLISHER_TOKEN: '', FACEKIT_STORE_URL: base, XDG_CONFIG_HOME: path.join(tmp, 'config'), ...env },
  })
  const credFile = () => path.join(tmp, 'config/openmemeband/facekit/credentials.json')

  it('publishes anonymously, prints the token with a claim link and saves it privately', async () => {
    const { stdout } = await cli(['publish', path.join(tmp, 'face'), '--no-wait'])
    expect(stdout).toContain(`\n${token}\n`)
    expect(stdout).toContain(`${base}/claim#token=${token}`)
    expect((await stat(credFile())).mode & 0o777).toBe(0o600)
    const saved = JSON.parse(await readFile(credFile(), 'utf8'))
    expect(saved.stores[base]).toMatchObject({ publisherId: 'pub_anon', token })
    expect(JSON.parse(await readFile(path.join(tmp, 'face/face.json'), 'utf8')).store).toEqual({ slug: 'my-face' })

    const upload = hits.find((h) => h.url === '/v1/faces')!
    expect(upload.auth).toBeUndefined()
    expect(upload.type).toMatch(/^multipart\/form-data/)
    const start = upload.body.indexOf(Buffer.from('PK\x03\x04'))
    const zip = unzipSync(new Uint8Array(upload.body.subarray(start)))
    expect(Object.keys(zip).sort()).toEqual(['aod.html', 'assets/CREDITS.txt', 'assets/fonts/Barlow-SemiBold.woff2', 'assets/fonts/BarlowCondensed-Bold.woff2', 'assets/fonts/OFL.txt', 'face.json', 'main.html'])
  })

  it('publishes later versions to the same face with the saved token', async () => {
    const { stdout } = await cli(['publish', path.join(tmp, 'face'), '--no-wait'])
    expect(stdout).not.toContain(token)
    const update = hits.find((h) => h.method === 'POST' && h.url === '/v1/faces/my-face/versions')!
    expect(update.auth).toBe(`Bearer ${token}`)
    expect(hits.filter((h) => h.url === '/v1/faces')).toHaveLength(1)
  })

  it('prefers OMB_PUBLISHER_TOKEN over the saved token', async () => {
    const before = hits.length
    expect((await cli(['status', 'ver_1'], { OMB_PUBLISHER_TOKEN: other })).stdout).toContain('Status: live')
    expect(hits.slice(before).map((h) => h.auth)).toEqual([`Bearer ${other}`])
  })

  it('shows the account with a claim link while it is anonymous', async () => {
    const { stdout } = await cli(['account'])
    expect(stdout).toContain('Anonymous 3fa2c1 (anonymous)')
    expect(stdout).toContain('My Face (my-face): 1.0.0 live')
    expect(stdout).toContain(`${base}/claim#token=${token}`)
  })

  it('reports store errors with a non-zero exit', async () => {
    await expect(cli(['status', 'ver_missing'])).rejects.toMatchObject({ code: 1, stderr: expect.stringContaining('404') })
  })
})
