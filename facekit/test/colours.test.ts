import { describe, expect, it } from 'vitest'
import { quantize } from '../src/compile/colours.ts'

describe('quantize', () => {
  it('keeps the last column of odd-width images (no doubled edge)', async () => {
    for (const width of [5, 11, 13, 17]) {
      const height = 6
      const rgba = new Uint8Array(width * height * 4)
      // an opaque stroke in the second-to-last column, transparent last column
      for (let y = 0; y < height; y++) rgba.set([255, 255, 255, 255], (y * width + width - 2) * 4)
      for (const colours of [4, 16, 64, 256]) {
        const out = await quantize({ rgba, width, height }, colours, false)
        expect(out.width).toBe(width)
        for (let y = 0; y < height; y++) {
          expect(out.rgba[(y * width + width - 2) * 4 + 3]).toBe(255)
          expect(out.rgba[(y * width + width - 1) * 4 + 3]).toBe(0)
        }
      }
    }
  })
})
