#!/usr/bin/env node
import { spawn } from 'node:child_process'
import { cp, mkdtemp, readFile, rm, stat, writeFile } from 'node:fs/promises'
import { createRequire } from 'node:module'
import os from 'node:os'
import path from 'node:path'
import { Command } from 'commander'
import { buildProject, type BuildResult } from './build.ts'
import { assetPath } from './paths.ts'
import { exists, loadProject } from './project.ts'
import { decodeFaceFile } from './render/decode.ts'
import { previewHtml, type PreviewTarget } from './render/previewHtml.ts'
import { DEFAULT_TARGET_ID, TARGETS, targetById } from './targets.ts'
import { DEFAULT_SIMULATION, SOURCES } from './format/sources.ts'
import { launchBrowser } from './compile/html.ts'
import { makeLuaPreview } from './lua/preview.ts'
import { withLua } from './render/sheets.ts'
import { api, claimUrl, credentialsPath, FINAL_STATUSES, loadCredentials, saveCredentials, storeUrl, StoreError, TOKEN_ENV, zipSource, type VersionStatus } from './store/client.ts'
import { unpackFace } from './unpack.ts'

const program = new Command()
const version = JSON.parse(await readFile(assetPath('package.json'), 'utf8')).version as string
program.name('facekit').description('Make watch faces for Xiaomi Smart Bands and Redmi Watches from HTML and CSS').version(version)

const kb = (n: number) => (n >= 1024 * 1024 ? `${(n / 1024 / 1024).toFixed(2)} MB` : `${Math.round(n / 1024)} KB`)

function printBuild(result: BuildResult, quiet = false): void {
  const r = result.report
  for (const w of r.warnings) console.log(`warning: ${w}`)
  for (const e of r.errors) console.error(`error: ${e}`)
  if (!result.ok) { console.error(`Build failed. Report: ${path.join(result.outDir, 'report.json')}`); return }
  if (quiet) return
  console.log(`\n${r.name} ${r.version} · ID ${r.id} · ${r.styles.length} style${r.styles.length > 1 ? 's' : ''} (${r.styles.join(', ')})${r.hasAod ? ' + always-on' : ''}`)
  for (const t of r.targets) {
    const target = targetById(t.id)
    const dir = path.join(result.outDir, t.id)
    console.log(`\n${t.id} · ${target.devices.join(', ')}${target.testedOnDevice ? '' : ' (not yet tested on the device)'}`)
    if (!t.ok) { console.log(`  failed: ${t.errors[0] ?? 'see report.json'}`); continue }
    console.log(`  face:    ${path.join(dir, 'face.face')} · ${kb(t.size)}`)
    console.log(`  sheet:   ${path.join(dir, 'sheet.png')}   ← show this to approve the design`)
    console.log(`  frames:  ${path.join(dir, 'frames.png')}`)
  }
}

program.command('init')
  .argument('<dir>', 'new project folder')
  .option('--name <name>', 'face name')
  .description('start a new face from the template')
  .action(async (dir: string, opts: { name?: string }) => {
    if (await exists(dir) && (await stat(dir)).isDirectory() && await exists(path.join(dir, 'face.json'))) throw new Error(`${dir} already has a face.json`)
    const template = assetPath('templates/basic')
    await cp(template, dir, { recursive: true, filter: (src) => src !== path.join(template, 'dist') })
    if (opts.name) {
      const file = path.join(dir, 'face.json')
      const face = JSON.parse(await readFile(file, 'utf8'))
      face.name = opts.name
      await writeFile(file, `${JSON.stringify(face, null, 2)}\n`)
    }
    console.log(`Created ${dir}. Edit main.html (and aod.html), then run: facekit build ${dir}`)
  })

program.command('build')
  .argument('<dir>', 'face project folder')
  .option('--id <id>', '9-digit face ID (default: face.json "id", else a fresh random one)')
  .option('--out <dir>', 'output folder (default: <dir>/dist)')
  .option('--json', 'print report.json only')
  .option('--target <id>', `build one target only (${TARGETS.map((t) => t.id).join(', ')}); it must be in face.json "targets"`)
  .option('--no-small-preview', "embed a full-screen preview (about 80 KB more per style on a Band 10)")
  .option('--no-share-across-styles', "store each style's data separately, even where it is identical")
  .option('--allow-unconfirmed-topics', 'build a Lua face that subscribes to dataman topics no band has confirmed, written out in quotes (can bootloop the band)')
  .description('build <target>/face.face for every target, previews decoded from it, sheet.png, frames.png and report.json')
  .action(async (dir: string, opts: { id?: string; out?: string; json?: boolean; target?: string; smallPreview?: boolean; shareAcrossStyles?: boolean; allowUnconfirmedTopics?: boolean }) => {
    const result = await buildProject(dir, {
      id: opts.id, target: opts.target, allowUnconfirmedTopics: opts.allowUnconfirmedTopics, out: opts.out, log: opts.json ? undefined : (l) => console.log(l),
      size: { smallPreview: opts.smallPreview, shareAcrossStyles: opts.shareAcrossStyles },
    })
    if (opts.json) console.log(JSON.stringify(result.report, null, 2))
    else printBuild(result)
    process.exitCode = result.ok ? 0 : 1
  })

program.command('check')
  .argument('<dir>', 'face project folder')
  .description('build into a temporary folder and list problems, without writing anything to the project')
  .action(async (dir: string) => {
    const tmp = await mkdtemp(path.join(os.tmpdir(), 'facekit-check-'))
    try {
      const result = await buildProject(dir, { out: tmp })
      printBuild(result, true)
      if (result.ok) {
        const r = result.report
        console.log(`OK: ${r.styles.length} style(s), ${r.warnings.length} warning(s)`)
        for (const t of r.targets) console.log(`  ${t.id}: ${t.ok ? kb(t.size) : `failed (${t.errors.length} error${t.errors.length === 1 ? '' : 's'})`}`)
      }
      process.exitCode = result.ok ? 0 : 1
    } finally {
      await rm(tmp, { recursive: true, force: true })
    }
  })

program.command('preview')
  .argument('<source>', 'face project folder (built first) or a .face/.bin file')
  .option('--out <file>', 'where to write preview.html')
  .option('--target <id>', 'a project: preview this target only; a face file: the screen it is for (default: guessed from its background)')
  .description('write preview.html: the built face in a device frame with target and style switchers and sliders (no server needed)')
  .action(async (source: string, opts: { out?: string; target?: string }) => {
    let outFile = opts.out
    const shown: PreviewTarget[] = []
    const project = (await stat(source)).isDirectory()
    if (project) {
      const result = await buildProject(source, { target: opts.target, log: (l) => console.log(l) })
      printBuild(result)
      if (!result.ok) { process.exitCode = 1; return }
      for (const t of result.targets) {
        if (!t.ok || !t.decoded) continue
        const target = targetById(t.id)
        shown.push({ id: t.id, label: target.devices.join(', '), screen: target, face: t.decoded })
      }
      outFile ??= path.join(result.outDir, 'preview.html')
    } else {
      const decoded = decodeFaceFile(new Uint8Array(await readFile(source)))
      const target = targetById(opts.target ?? guessTarget(decoded))
      shown.push({ id: target.id, label: target.devices.join(', '), screen: target, face: decoded })
      outFile ??= source.replace(/\.(face|bin)$/i, '') + '.preview.html'
    }
    if (shown.some((t) => t.face.styles.some((s) => s.normal.some((e) => e.kind === 'lua')))) {
      // What the script draws at the default values; the sliders don't re-run it.
      const browser = await launchBrowser()
      const warnings: string[] = []
      try {
        for (const t of shown) {
          const lua = makeLuaPreview(browser, t.face.files, warnings)
          for (const style of t.face.styles) style.normal = await withLua(style.normal, DEFAULT_SIMULATION, lua)
        }
      } finally {
        await browser.close()
      }
      // A project's build has printed these already.
      if (!project) for (const w of new Set(warnings)) console.log(`warning: ${w}`)
    }
    const html = await previewHtml(shown)
    // In the output folder, replace a link rather than write through it, as the build does with its own files.
    if (project && opts.out === undefined) await rm(outFile, { force: true })
    await writeFile(outFile, html)
    console.log(`Preview: ${path.resolve(outFile)}`)
  })

/** The target whose screen a face file's background fills, else the Band 10's. */
function guessTarget(face: ReturnType<typeof decodeFaceFile>): string {
  const bg = face.styles[0]?.normal.find((e) => e.kind === 'image' && e.x === 0 && e.y === 0)
  const size = bg?.kind === 'image' ? `${bg.image.width}x${bg.image.height}` : ''
  return TARGETS.find((t) => t.id.endsWith(`-${size}`))?.id ?? DEFAULT_TARGET_ID
}

program.command('unpack')
  .argument('<face>', '.face or .bin file')
  .argument('<dir>', 'output folder')
  .description('write every image of a face file as PNG, plus elements.json')
  .action(async (file: string, dir: string) => {
    const r = await unpackFace(file, dir)
    console.log(`Wrote ${r.images} images from ${r.styles} style(s) to ${dir}`)
  })

program.command('install-browser')
  .option('--with-deps', 'also install the system libraries Chromium needs (Linux, needs root)')
  .description("download the Chromium build Facekit's renderer expects (not needed when FACEKIT_CHROMIUM is set)")
  .action(async (opts: { withDeps?: boolean }) => {
    // Use the installer of the exact renderer version Facekit depends on, so the browser revision matches.
    const cli = path.join(path.dirname(createRequire(import.meta.url).resolve('playwright-core/package.json')), 'cli.js')
    const args = [cli, 'install', ...(opts.withDeps ? ['--with-deps'] : []), 'chromium']
    const code = await new Promise<number>((resolve) => spawn(process.execPath, args, { stdio: 'inherit' }).on('close', (c) => resolve(c ?? 1)))
    if (code !== 0) throw new Error(`Chromium install failed (exit ${code})`)
  })

program.command('sources')
  .description('list the live values data-omb can show')
  .action(() => {
    for (const s of SOURCES) console.log(`${s.name.padEnd(15)} ${String(s.min).padStart(4)}–${String(s.max).padEnd(6)} ${s.label}${s.checked ? '' : ' (not yet checked on a band)'}${s.note ? `\n${' '.repeat(28)}${s.note}` : ''}`)
  })

// ---------- community store ----------

async function requireCredentials() {
  const creds = await loadCredentials()
  if (!creds) throw new Error(`No store token for ${storeUrl()}. Publish once with \`facekit publish\` (it creates one), set ${TOKEN_ENV}, or save one with \`facekit login --token …\`.`)
  return creds
}

function printVersion(v: VersionStatus): void {
  console.log(`Status: ${v.status}${v.version ? ` · version ${v.version}` : ''}${v.bandId ? ` · band ID ${v.bandId}` : ''}`)
  if (v.moderation && typeof v.moderation === 'object') {
    const m = v.moderation as Record<string, unknown>
    const scores = (m.scores ?? m) as Record<string, unknown>
    const parts = Object.entries(scores).filter(([, val]) => typeof val === 'number').map(([k, val]) => `${k} ${(val as number).toFixed(2)}`)
    if (parts.length) console.log(`Moderation: ${parts.join(', ')}`)
  }
  for (const w of v.warnings ?? []) console.log(`warning: ${w}`)
  const why = v.reason ?? v.buildError ?? v.reviewNote
  if (why) console.log(`${v.status === 'failed' ? 'Error' : 'Note'}: ${why}`)
  const previews = (v.files?.previews ?? []).filter((u): u is string => !!u)
  if (v.files?.sheet) console.log(`Preview sheet: ${v.files.sheet}`)
  else if (previews.length) console.log(`Previews:\n  ${previews.join('\n  ')}`)
  if (v.status === 'failed' && v.files?.buildLog) console.log(`Build log: ${v.files.buildLog}`)
  const explain: Record<string, string> = {
    queued: 'Waiting for the builder.', building: 'The store is rebuilding the face from source.', moderating: 'Checking the images and text.',
    live: 'It is in the community store now.', review: 'A person will look at it before it goes live.',
    rejected: 'It was not accepted. If you think that is wrong: facekit appeal <versionId> --message "…"', failed: 'The store could not build it; see the build log.',
  }
  if (explain[v.status]) console.log(explain[v.status])
}

function printNewToken(token: string): void {
  const rule = '─'.repeat(64)
  console.log(`
Published anonymously. This is your publisher token, shown only once and saved in ${credentialsPath()}:

${rule}
${token}
${rule}

Anyone with it can publish as you, so keep it private. To move these faces into an account,
sign in on the store and claim them:

  ${claimUrl(token)}

Until then, keep the token: it is the only way to update these faces.
`)
}

program.command('publish')
  .argument('<dir>', 'face project folder')
  .option('--no-wait', 'return right after uploading')
  .description('upload the face source to the community store; the store rebuilds, checks and lists it')
  .action(async (dir: string, opts: { wait: boolean }) => {
    const project = await loadProject(dir)
    // Scripts can read and write files on the band, so the store doesn't take them until that's understood.
    if (project.face.lua) throw new Error('The store doesn\'t take Lua faces yet. Share the built face.face directly instead.')
    const creds = await loadCredentials()
    const zip = await zipSource(project.dir)
    const form = new FormData()
    form.append('source', new Blob([zip as BlobPart], { type: 'application/zip' }), 'source.zip')
    const slug = project.face.store?.slug
    if (slug && !creds) throw new Error(`face.json says this face is "${slug}" in the store, but there is no token to update it. Set ${TOKEN_ENV} or run \`facekit login --token …\`.`)
    const res = await api<{ slug: string; versionId: string; status: string; publisherId: string; token: string | null }>(
      'POST', slug ? `/v1/faces/${encodeURIComponent(slug)}/versions` : '/v1/faces', { token: creds?.token, form },
    )
    const token = creds?.token ?? res.token
    if (!token) throw new Error('The store did not return a publisher token.')
    if (!creds) {
      await saveCredentials({ token, publisherId: res.publisherId, savedAt: new Date().toISOString() })
      printNewToken(token)
    }
    if (!slug) {
      const file = path.join(project.dir, 'face.json')
      const raw = JSON.parse(await readFile(file, 'utf8'))
      raw.store = { slug: res.slug }
      await writeFile(file, `${JSON.stringify(raw, null, 2)}\n`)
      console.log(`Saved the store slug "${res.slug}" in face.json, so the next publish updates this face.`)
    }
    console.log(`Uploaded ${project.face.name} ${project.face.version} (version ${res.versionId}).`)
    if (!opts.wait) { console.log(`Check it with: facekit status ${res.versionId}`); return }
    const started = Date.now()
    let last = ''
    let v: VersionStatus = { status: res.status }
    while (!FINAL_STATUSES.has(v.status) && Date.now() - started < 10 * 60_000) {
      await new Promise((r) => setTimeout(r, 4000))
      v = await api<VersionStatus>('GET', `/v1/versions/${encodeURIComponent(res.versionId)}`, { token })
      if (v.status !== last) { console.log(`… ${v.status}`); last = v.status }
    }
    printVersion(v)
  })

program.command('status')
  .argument('<versionId>', 'version ID printed by publish')
  .description('show a published version: build, moderation and store status')
  .action(async (id: string) => {
    const creds = await requireCredentials()
    printVersion(await api<VersionStatus>('GET', `/v1/versions/${encodeURIComponent(id)}`, { token: creds.token }))
  })

program.command('appeal')
  .argument('<versionId>')
  .requiredOption('--message <text>', 'why the face should be accepted')
  .description('ask a person to review a rejected version')
  .action(async (id: string, opts: { message: string }) => {
    const creds = await requireCredentials()
    printVersion(await api<VersionStatus>('POST', `/v1/versions/${encodeURIComponent(id)}/appeal`, { token: creds.token, json: { message: opts.message } }))
  })

type Me = { id: string; name: string; anonymous: boolean; faces: { slug: string; name: string; versions: { version: string; status: string }[] }[] }

program.command('account')
  .description('your publisher name and faces')
  .action(async () => {
    const creds = await requireCredentials()
    const me = await api<Me>('GET', '/v1/me', { token: creds.token })
    console.log(`${me.name}${me.anonymous ? ' (anonymous)' : ''} · ${storeUrl()}/u/${me.id}`)
    for (const f of me.faces) console.log(`  ${f.name} (${f.slug}): ${f.versions.map((v) => `${v.version} ${v.status}`).join(', ') || 'no versions'}`)
    if (me.anonymous) console.log(`\nTo move these faces into an account, sign in on the store and claim them:\n  ${claimUrl(creds.token)}`)
  })

program.command('login')
  .requiredOption('--token <token>', 'a publisher token (omb_pub_…)')
  .description('save a publisher token, e.g. one made on the store website or on another machine')
  .action(async (opts: { token: string }) => {
    if (!/^omb_pub_[A-Za-z0-9_-]{16,}$/.test(opts.token)) throw new Error('That does not look like a publisher token (omb_pub_…)')
    const me = await api<Me>('GET', '/v1/me', { token: opts.token })
    await saveCredentials({ token: opts.token, publisherId: me.id, savedAt: new Date().toISOString() })
    console.log(`Saved the token for ${me.name} in ${credentialsPath()}`)
  })

try {
  await program.parseAsync()
} catch (error) {
  console.error(`error: ${error instanceof StoreError && error.status ? `store said ${error.status}: ` : ''}${(error as Error).message}`)
  process.exitCode = 1
}
