import { existsSync } from 'node:fs'
import path from 'node:path'
import { describe, expect, it } from 'vitest'
import { facePageFile } from '../src/compile/html.ts'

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
})
