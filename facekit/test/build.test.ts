// End-to-end: build the starter template in Chromium, then check the built files.
// The bigger examples, Lua faces and test pages are built in example-*.test.ts and build-*.test.ts, next to this
// file's builds.
// Needs Chromium: set FACEKIT_CHROMIUM, or run `facekit install-browser`. Skipped when neither is there.
import { cp, readFile, writeFile } from 'node:fs/promises'
import path from 'node:path'
import type { Browser } from 'playwright-core'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import { buildProject, type BuildResult } from '../src/build.ts'
import { checkExample, haveChromium, ROOT, startBuilds, stopBuilds, targetFiles, type Example } from './examples.ts'

const TEMPLATE: Example = { dir: 'templates/basic', id: '712345678', styles: ['Mint', 'Coral'], targets: ['band-212x520', 'band-192x490', 'band-336x480', 'watch-432x514'] }

describe.skipIf(!haveChromium)('facekit build', () => {
  let browser: Browser
  let tmp: string
  let template: BuildResult

  beforeAll(async () => {
    ({ browser, tmp } = await startBuilds())
    template = await buildProject(path.join(ROOT, TEMPLATE.dir), { id: TEMPLATE.id, out: path.join(tmp, TEMPLATE.dir), browser })
  })
  afterAll(() => stopBuilds(browser, tmp))

  checkExample(TEMPLATE, () => template)

  // The Band 10's own layout; the --target test below rebuilds the layout the other targets share.
  it('is deterministic: the same source and ID give the same bytes', async () => {
    const again = await buildProject(path.join(ROOT, TEMPLATE.dir), { id: TEMPLATE.id, out: path.join(tmp, 'again'), browser, target: 'band-212x520' })
    expect(again.report.targets.map((t) => t.sha256)).toEqual([template.report.targets[0]!.sha256])
  }, 180_000)

  it('builds one target with --target, and refuses targets a face cannot use', async () => {
    const one = await buildProject(path.join(ROOT, 'templates/basic'), { id: '712345678', out: path.join(tmp, 'one'), browser, target: 'band-192x490' })
    expect(one.report.targets.map((t) => t.id)).toEqual(['band-192x490'])
    expect(one.report.files).toEqual(targetFiles('band-192x490', ['Mint', 'Coral']))
    expect(one.report.sha256).toBe(template.report.targets[1]!.sha256)
    const missing = await buildProject(path.join(ROOT, 'examples/orbit-bands'), { id: '712345678', out: path.join(tmp, 'missing'), browser, target: 'band-192x490' })
    expect(missing.ok).toBe(false)
    expect(missing.report.errors.join(' ')).toMatch(/band-192x490/)

    // A fixed 212×520 layout doesn't go on a watch, and Lua only runs on the Band 10.
    const dir = path.join(tmp, 'targets-src')
    await cp(path.join(ROOT, 'test/fixtures/lua-face'), dir, { recursive: true })
    const json = JSON.parse(await readFile(path.join(dir, 'face.json'), 'utf8'))
    await writeFile(path.join(dir, 'face.json'), JSON.stringify({ ...json, targets: ['band-212x520', 'band-192x490'] }))
    const mixed = await buildProject(dir, { id: '712345684', out: path.join(tmp, 'targets'), browser })
    expect(mixed.ok).toBe(true)
    expect(mixed.report.targets.map((t) => t.ok)).toEqual([true, false])
    expect(mixed.report.targets[1]!.errors.join(' ')).toMatch(/Lua faces build only for band-212x520/)
    expect(mixed.report.files.every((f) => f.startsWith('band-212x520/'))).toBe(true)

    const watch = path.join(tmp, 'watch-src')
    await cp(path.join(ROOT, 'test/fixtures/widgets'), watch, { recursive: true })
    const widgets = JSON.parse(await readFile(path.join(watch, 'face.json'), 'utf8'))
    await writeFile(path.join(watch, 'face.json'), JSON.stringify({ ...widgets, targets: ['watch-432x514'] }))
    const fixed = await buildProject(watch, { id: '712345685', out: path.join(tmp, 'watch'), browser })
    expect(fixed.ok).toBe(false)
    expect(fixed.report.targets[0]!.errors.join(' ')).toMatch(/"responsive": true/)
  }, 180_000)
})
