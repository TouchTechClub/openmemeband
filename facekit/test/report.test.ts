// report.json for a face over the size limit, with the limit lowered so a small face goes over it, and for a build
// that throws. Needs Chromium.
import { existsSync } from 'node:fs'
import { chmod, cp, mkdtemp, readFile, rm } from 'node:fs/promises'
import os from 'node:os'
import path from 'node:path'
import { chromium } from 'playwright-core'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import { buildProject } from '../src/build.ts'

const ROOT = path.resolve(import.meta.dirname, '..')
const haveChromium = !!process.env.FACEKIT_CHROMIUM || existsSync(chromium.executablePath())

describe.skipIf(!haveChromium)('report.json', () => {
  let tmp: string
  beforeAll(async () => { tmp = await mkdtemp(path.join(os.tmpdir(), 'facekit-report-')) })
  afterAll(async () => { if (tmp) await rm(tmp, { recursive: true, force: true }) })

  it('says a face over the limit was not written: ok false, size 0, no sha256, no face file', async () => {
    const dir = path.join(tmp, 'src')
    await cp(path.join(ROOT, 'test/fixtures/widgets'), dir, { recursive: true })
    await cp(path.join(ROOT, 'templates/basic/assets'), path.join(dir, 'assets'), { recursive: true })
    const out = path.join(tmp, 'out')
    const result = await buildProject(dir, { id: '712345695', out, maxFaceBytes: 10_000 })
    expect(result.ok).toBe(false)
    const report = JSON.parse(await readFile(path.join(out, 'report.json'), 'utf8'))
    expect(report.targets).toMatchObject([{ id: 'band-212x520', ok: false, size: 0, sha256: null }])
    expect(report.targets[0].errors.join(' ')).toMatch(/the limit is 0\.01 MB/)
    expect([report.size, report.sha256]).toEqual([0, null])
    expect(existsSync(path.join(out, 'band-212x520', 'face.face'))).toBe(false)
    // The previews are still written, to help trim the face.
    expect(existsSync(path.join(out, 'band-212x520', 'sheet.png'))).toBe(true)
    expect(report.files).not.toContain('band-212x520/face.face')
  }, 180_000)

  it.skipIf(process.getuid?.() === 0)('writes a report that matches a build that throws, replacing the last one', async () => {
    const dir = path.join(tmp, 'throws')
    await cp(path.join(ROOT, 'test/fixtures/widgets'), dir, { recursive: true })
    await cp(path.join(ROOT, 'templates/basic/assets'), path.join(dir, 'assets'), { recursive: true })
    const out = path.join(tmp, 'throws-out')
    expect((await buildProject(dir, { id: '712345696', out })).ok).toBe(true)
    // main.html can't be read: the build throws on the way.
    await chmod(path.join(dir, 'main.html'), 0)
    try {
      const failed = await buildProject(dir, { id: '712345696', out })
      expect(failed.ok).toBe(false)
      const report = JSON.parse(await readFile(path.join(out, 'report.json'), 'utf8'))
      expect(report.errors.join(' ')).toMatch(/EACCES/)
      expect(report.targets.map((t: { ok: boolean; size: number; sha256: string | null }) => [t.ok, t.size, t.sha256])).toEqual([[false, 0, null]])
      expect(report.files).toEqual([])
      expect(existsSync(path.join(out, 'band-212x520', 'face.face'))).toBe(false)
      // A fresh folder gets a report too.
      const fresh = path.join(tmp, 'throws-fresh')
      expect((await buildProject(dir, { id: '712345696', out: fresh })).ok).toBe(false)
      expect(JSON.parse(await readFile(path.join(fresh, 'report.json'), 'utf8')).errors.join(' ')).toMatch(/EACCES/)
    } finally {
      await chmod(path.join(dir, 'main.html'), 0o644)
    }
  }, 180_000)
})
