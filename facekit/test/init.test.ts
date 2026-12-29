import { execFile } from 'node:child_process'
import { cp, mkdir, mkdtemp, readdir, readFile, rm, symlink } from 'node:fs/promises'
import os from 'node:os'
import path from 'node:path'
import { promisify } from 'node:util'
import { describe, expect, it } from 'vitest'
import { packageRoot } from '../src/paths.ts'

describe('facekit init', () => {
  it('copies the template when Facekit is installed under a folder whose name starts with "dist"', async () => {
    const tmp = await mkdtemp(path.join(os.tmpdir(), 'facekit-init-'))
    try {
      const pkg = path.join(tmp, 'distro', 'facekit')
      await mkdir(pkg, { recursive: true })
      for (const part of ['src', 'templates', 'package.json', 'targets.json']) await cp(path.join(packageRoot(), part), path.join(pkg, part), { recursive: true })
      for (const part of ['node_modules', 'fonts']) await symlink(path.join(packageRoot(), part), path.join(pkg, part))
      // Output of a build of the template itself, which a new project must not get.
      await mkdir(path.join(pkg, 'templates', 'basic', 'dist'), { recursive: true })
      const face = path.join(tmp, 'my-face')
      await promisify(execFile)(process.execPath, [path.join(pkg, 'src', 'cli.ts'), 'init', face, '--name', 'Mine'])
      expect((await readdir(face)).sort()).toEqual(['aod.html', 'assets', 'face.json', 'main.html'])
      expect(JSON.parse(await readFile(path.join(face, 'face.json'), 'utf8')).name).toBe('Mine')
    } finally {
      await rm(tmp, { recursive: true, force: true })
    }
  })
})
