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
import { previewHtml } from './render/previewHtml.ts'
import { DEFAULT_SIMULATION, SOURCES } from './format/sources.ts'
import { launchBrowser } from './compile/html.ts'
import { makeLuaPreview } from './lua/preview.ts'
import { withLua } from './render/sheets.ts'
import { api, credentialsPath, FINAL_STATUSES, loadCredentials, saveCredentials, storeUrl, StoreError, zipSource, type VersionStatus } from './store/client.ts'
import { unpackFace } from './unpack.ts'

const program = new Command()
const version = JSON.parse(await readFile(assetPath('package.json'), 'utf8')).version as string
program.name('facekit').description('Make Xiaomi Smart Band 10 watch faces from HTML and CSS').version(version)

const kb = (n: number) => (n >= 1024 * 1024 ? `${(n / 1024 / 1024).toFixed(2)} MB` : `${Math.round(n / 1024)} KB`)

function printBuild(result: BuildResult, quiet = false): void {
  const r = result.report
  for (const w of r.warnings) console.log(`warning: ${w}`)
  for (const e of r.errors) console.error(`error: ${e}`)
  if (!result.ok) { console.error(`Build failed. Report: ${path.join(result.outDir, 'report.json')}`); return }
  if (quiet) return
  console.log(`\n${r.name} ${r.version} · ID ${r.id} · ${r.styles.length} style${r.styles.length > 1 ? 's' : ''} (${r.styles.join(', ')})${r.hasAod ? ' + always-on' : ''} · ${kb(r.size)}`)
  console.log(`  face:    ${path.join(result.outDir, 'face.face')}`)
  console.log(`  sheet:   ${path.join(result.outDir, 'sheet.png')}   ← show this to approve the design`)
  console.log(`  frames:  ${path.join(result.outDir, 'frames.png')}`)
}

program.command('init')
  .argument('<dir>', 'new project folder')
  .option('--name <name>', 'face name')
  .description('start a new face from the template')
  .action(async (dir: string, opts: { name?: string }) => {
    if (await exists(dir) && (await stat(dir)).isDirectory() && await exists(path.join(dir, 'face.json'))) throw new Error(`${dir} already has a face.json`)
    await cp(assetPath('templates/basic'), dir, { recursive: true, filter: (src) => !src.includes(`${path.sep}dist`) })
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
  .option('--no-small-preview', 'embed a full 212×520 preview (about 80 KB more per style)')
  .option('--no-share-across-styles', "store each style's data separately, even where it is identical")
  .option('--allow-unconfirmed-topics', 'build a Lua face that subscribes to dataman topics no band has confirmed (can bootloop the band)')
  .description('build face.face, previews decoded from it, sheet.png, frames.png and report.json')
  .action(async (dir: string, opts: { id?: string; out?: string; json?: boolean; smallPreview?: boolean; shareAcrossStyles?: boolean; allowUnconfirmedTopics?: boolean }) => {
    const result = await buildProject(dir, {
      id: opts.id, allowUnconfirmedTopics: opts.allowUnconfirmedTopics, out: opts.out, log: opts.json ? undefined : (l) => console.log(l),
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
      if (result.ok) console.log(`OK: ${result.report.styles.length} style(s), ${kb(result.report.size)}, ${result.report.warnings.length} warning(s)`)
      process.exitCode = result.ok ? 0 : 1
    } finally {
      await rm(tmp, { recursive: true, force: true })
    }
  })

program.command('preview')
  .argument('<target>', 'face project folder (built first) or a .face/.bin file')
  .option('--out <file>', 'where to write preview.html')
  .description('write preview.html: the built face in a band frame with a style switcher and sliders (no server needed)')
  .action(async (target: string, opts: { out?: string }) => {
    let faceFile = target
    let outFile = opts.out
    if ((await stat(target)).isDirectory()) {
      const result = await buildProject(target, { log: (l) => console.log(l) })
      printBuild(result)
      if (!result.ok) { process.exitCode = 1; return }
      faceFile = path.join(result.outDir, 'face.face')
      outFile ??= path.join(result.outDir, 'preview.html')
    }
    outFile ??= faceFile.replace(/\.(face|bin)$/i, '') + '.preview.html'
    const decoded = decodeFaceFile(new Uint8Array(await readFile(faceFile)))
    if (decoded.styles.some((s) => s.normal.some((e) => e.kind === 'lua'))) {
      // What the script draws at the default values; the sliders don't re-run it.
      const browser = await launchBrowser()
      try {
        const lua = makeLuaPreview(browser, decoded.files, [])
        for (const style of decoded.styles) style.normal = await withLua(style.normal, DEFAULT_SIMULATION, lua)
      } finally {
        await browser.close()
      }
    }
    await writeFile(outFile, await previewHtml(decoded))
    console.log(`Preview: ${path.resolve(outFile)}`)
  })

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
  if (!creds) throw new Error(`No store token for ${storeUrl()}. Publish once with \`facekit publish\` (it creates one), or save one with \`facekit login --token …\`.`)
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

program.command('publish')
  .argument('<dir>', 'face project folder')
  .option('--name <displayName>', 'publisher name shown in the store (first publish only; default: face.json author)')
  .option('--no-wait', 'return right after uploading')
  .description('upload the face source to the community store; the store rebuilds, checks and lists it')
  .action(async (dir: string, opts: { name?: string; wait: boolean }) => {
    const project = await loadProject(dir)
    // Scripts can read and write files on the band, so the store doesn't take them until that's understood.
    if (project.face.lua) throw new Error('The store doesn\'t take Lua faces yet. Share the built face.face directly instead.')
    let creds = await loadCredentials()
    if (!creds) {
      const displayName = opts.name ?? project.face.author
      const created = await api<{ publisherId: string; token: string }>('POST', '/v1/publishers', { json: { displayName } })
      creds = { publisherId: created.publisherId, token: created.token, displayName, savedAt: new Date().toISOString() }
      await saveCredentials(creds)
      console.log(`Created publisher "${displayName}". Your token (shown only once) is saved in ${credentialsPath()}:\n\n  ${created.token}\n`)
      console.log('Keep a copy somewhere safe: you need it to update your faces. To be able to recover it by email, run: facekit account email you@example.com\n')
    }
    const zip = await zipSource(project.dir)
    const form = new FormData()
    form.append('source', new Blob([zip as BlobPart], { type: 'application/zip' }), 'source.zip')
    const slug = project.face.store?.slug
    const res = await api<{ slug: string; versionId: string; status: string }>('POST', slug ? `/v1/faces/${encodeURIComponent(slug)}/versions` : '/v1/faces', { token: creds.token, form })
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
      v = await api<VersionStatus>('GET', `/v1/versions/${encodeURIComponent(res.versionId)}`, { token: creds.token })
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

const account = program.command('account').description('your publisher account')
account.command('show', { isDefault: true }).description('publisher, email and your faces').action(async () => {
  const creds = await requireCredentials()
  const me = await api<Record<string, unknown>>('GET', '/v1/me', { token: creds.token })
  console.log(JSON.stringify(me, null, 2))
})
account.command('email').argument('<email>').description('add an email (optional) so a lost token can be recovered').action(async (email: string) => {
  const creds = await requireCredentials()
  await api('POST', '/v1/me/email', { token: creds.token, json: { email } })
  console.log(`Sent a verification link to ${email}. Open it to finish.`)
})
account.command('recover').argument('<email>').description('email a recovery link (only for a verified email); the link shows a new token').action(async (email: string) => {
  await api('POST', '/v1/auth/recover', { json: { email } })
  console.log('If that email is verified, a recovery link is on its way. Then save the new token with: facekit login --token <token>')
})

program.command('login')
  .requiredOption('--token <token>', 'a publisher token (omb_pub_…)')
  .description('save a publisher token, e.g. after recovery or on a new machine')
  .action(async (opts: { token: string }) => {
    if (!/^omb_pub_[A-Za-z0-9_-]{16,}$/.test(opts.token)) throw new Error('That does not look like a publisher token (omb_pub_…)')
    const me = await api<{ id?: string; publisherId?: string; displayName?: string }>('GET', '/v1/me', { token: opts.token })
    await saveCredentials({ publisherId: me.publisherId ?? me.id ?? '', token: opts.token, displayName: me.displayName, savedAt: new Date().toISOString() })
    console.log(`Saved the token for ${me.displayName ?? 'your publisher'} in ${credentialsPath()}`)
  })

program.command('token')
  .argument('<action>', 'rotate')
  .description('rotate: get a new token; the old one stops working')
  .action(async (action: string) => {
    if (action !== 'rotate') throw new Error('Only "facekit token rotate" is supported')
    const creds = await requireCredentials()
    const res = await api<{ token: string }>('POST', '/v1/me/token/rotate', { token: creds.token })
    await saveCredentials({ ...creds, token: res.token, savedAt: new Date().toISOString() })
    console.log(`New token saved in ${credentialsPath()}:\n\n  ${res.token}\n\nThe old one no longer works.`)
  })

try {
  await program.parseAsync()
} catch (error) {
  console.error(`error: ${error instanceof StoreError && error.status ? `store said ${error.status}: ` : ''}${(error as Error).message}`)
  process.exitCode = 1
}
