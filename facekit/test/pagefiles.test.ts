import { existsSync, mkdirSync, mkdtempSync, rmSync, symlinkSync, writeFileSync } from 'node:fs'
import os from 'node:os'
import path from 'node:path'
import { describe, expect, it } from 'vitest'
import { AnimationTooBig, facePageFile, lintHtml, readAnimatedImage } from '../src/compile/html.ts'
import { safeFileName } from '../src/unpack.ts'

describe('face page files', () => {
  const root = path.resolve('/tmp/project')

  it('serves project files from the project folder only', () => {
    expect(facePageFile(root, '/assets/bg.png')).toBe(path.join(root, 'assets/bg.png'))
    expect(facePageFile(root, '/../secret.txt')).toBeNull()
    expect(facePageFile(root, '/assets/%2e%2e/%2e%2e/secret.txt')).toBeNull()
  })

  it("serves Facekit's own fonts, and nothing else from its folder", () => {
    const font = facePageFile(root, '/@facekit/fonts/Barlow-Bold.woff2')
    expect(font).not.toBeNull()
    expect(existsSync(font!)).toBe(true)
    expect(existsSync(facePageFile(root, '/@facekit/fonts/Urbanist-Bold.woff2')!)).toBe(true)
    expect(facePageFile(root, '/@facekit/fonts/../package.json')).toBeNull()
    expect(facePageFile(root, '/@facekit/fonts/%2e%2e%2fpackage.json')).toBeNull()
    expect(facePageFile(root, '/@facekit/fonts/OFL-Barlow.txt')).toBeNull()
  })

  it('answers a malformed escape with no file instead of throwing', () => {
    expect(facePageFile(root, '/a%ZZ.png')).toBeNull()
    expect(facePageFile(root, '/@facekit/fonts/%E0%A4%A.woff2')).toBeNull()
  })

  it('refuses a symbolic link that leads out of the project folder', () => {
    const tmp = mkdtempSync(path.join(os.tmpdir(), 'facekit-links-'))
    try {
      const project = path.join(tmp, 'project')
      mkdirSync(path.join(project, 'assets'), { recursive: true })
      writeFileSync(path.join(tmp, 'secret.txt'), 'secret')
      writeFileSync(path.join(project, 'assets', 'bg.png'), 'png')
      symlinkSync(path.join(tmp, 'secret.txt'), path.join(project, 'assets', 'leak.png'))
      symlinkSync(path.join(project, 'assets', 'bg.png'), path.join(project, 'assets', 'alias.png'))
      expect(facePageFile(project, '/assets/leak.png')).toBeNull()
      expect(facePageFile(project, '/assets/alias.png')).toBe(path.join(project, 'assets', 'alias.png'))
      expect(facePageFile(project, '/assets/bg.png')).toBe(path.join(project, 'assets', 'bg.png'))
    } finally {
      rmSync(tmp, { recursive: true, force: true })
    }
  })
})

describe('HTML checks', () => {
  it('refuses a remote stylesheet however it is imported, with one error each', () => {
    const errors = (css: string) => lintHtml(`<style>${css}</style><div data-omb="hour">{v}</div>`, 'main.html').errors
    for (const css of ['@import "https://example.com/x.css";', "@import '//example.com/x.css';", '@import"http://example.com/x.css" screen;', '@import url("https://example.com/x.css");']) {
      expect([css, errors(css).length]).toEqual([css, 1])
    }
    expect(errors('@import "assets/x.css"; @import url(assets/y.css);')).toEqual([])
  })
})

describe('unpacked file names', () => {
  it('keeps packed files inside files/ on any system', () => {
    expect(safeFileName('_lua/main.lua')).toBe(true)
    expect(safeFileName('_lua/img/a.bin')).toBe(true)
    for (const bad of ['', '/etc/x', '../x', '_lua/../../x', '_lua\\..\\..\\x', 'C:x', '_lua//x', './x', 'a\0b']) expect(safeFileName(bad)).toBe(false)
  })
})

describe('animated images', () => {
  it('refuses too many frames or pixels before decoding them', async () => {
    const sharp = (await import('sharp')).default
    const frame = (background: string) => sharp({ create: { width: 10, height: 10, channels: 4, background } }).png().toBuffer()
    const frames = await Promise.all(['#f00', '#0f0', '#00f', '#ff0'].map(frame))
    const tmp = mkdtempSync(path.join(os.tmpdir(), 'facekit-anim-'))
    try {
      const file = path.join(tmp, 'a.gif')
      writeFileSync(file, await sharp(frames, { join: { animated: true } }).gif({ delay: [100, 100, 100, 100] }).toBuffer())
      expect((await readAnimatedImage(file, 1, 255)).frames).toHaveLength(4)
      await expect(readAnimatedImage(file, 1, 3)).rejects.toThrow(new AnimationTooBig('4 frames; the band allows 3. Keep fewer with data-omb-every="2"'))
      expect((await readAnimatedImage(file, 2, 3)).frames).toHaveLength(4)
      await expect(readAnimatedImage(file, 1, 255, 399)).rejects.toThrow('10×10 with 4 frames is too big to read')
    } finally {
      rmSync(tmp, { recursive: true, force: true })
    }
  })
})
