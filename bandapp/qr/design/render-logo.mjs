// The app's logo (src/common/logo.png) and launcher icon (src/common/icon-128.png): a QR-like glyph in the Halo accent on a black circle.
// Pure Node (zlib only), no downloads. Run with: node design/render-logo.mjs
//
// The band draws a palette PNG's transparent pixels black, so this writes truecolour + alpha
// (RGBA, colour type 6) like every bundled PNG (bandapp/README.md).
import { deflateSync } from 'node:zlib'
import { writeFileSync } from 'node:fs'

const ACCENT = [0x3e, 0xe0, 0x8f]
const BLACK = [0, 0, 0]

// 11 x 11 modules: three finder squares and a few data modules.
const GLYPH = [
  '11111.11111',
  '1...1.1...1',
  '1.1.1.1.1.1',
  '1...1.1...1',
  '11111.11111',
  '......1.1..',
  '11111.1.111',
  '1...1...1..',
  '1.1.1.11.11',
  '1...1.1..1.',
  '11111.11.11',
]

// Drawn on a 192 px canvas (10 px modules) and scaled to `size`.
function render(size) {
  const k = size / 192
  const module = 10 * k
  const offset = (size - GLYPH.length * module) / 2
  const glyphAt = (x, y) => {
    const gx = Math.floor((x - offset) / module)
    const gy = Math.floor((y - offset) / module)
    if (gx < 0 || gy < 0 || gx >= GLYPH.length || gy >= GLYPH.length) return false
    return GLYPH[gy][gx] === '1'
  }
  // 4 x 4 supersampling for a smooth circle edge. At 192 px the glyph's module edges sit on whole
  // pixels, so it stays crisp; at other sizes its edges are antialiased too.
  const SS = 4
  const R = size / 2
  const pixels = Buffer.alloc(size * size * 4)
  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      let inside = 0
      let lit = 0
      for (let sy = 0; sy < SS; sy++) {
        for (let sx = 0; sx < SS; sx++) {
          const px = x + (sx + 0.5) / SS
          const py = y + (sy + 0.5) / SS
          if ((px - R) * (px - R) + (py - R) * (py - R) <= R * R) inside++
          if (glyphAt(px, py)) lit++
        }
      }
      const o = (y * size + x) * 4
      for (let c = 0; c < 3; c++) pixels[o + c] = Math.round(BLACK[c] + ((ACCENT[c] - BLACK[c]) * lit) / (SS * SS))
      pixels[o + 3] = Math.round((255 * inside) / (SS * SS))
    }
  }
  return encode(size, pixels)
}

const CRC_TABLE = new Int32Array(256).map((_, n) => {
  let c = n
  for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1
  return c
})
function crc32(buf) {
  let c = -1
  for (const b of buf) c = CRC_TABLE[(c ^ b) & 0xff] ^ (c >>> 8)
  return (c ^ -1) >>> 0
}
function chunk(type, data) {
  const len = Buffer.alloc(4)
  len.writeUInt32BE(data.length)
  const body = Buffer.concat([Buffer.from(type, 'ascii'), data])
  const crc = Buffer.alloc(4)
  crc.writeUInt32BE(crc32(body))
  return Buffer.concat([len, body, crc])
}

function encode(size, pixels) {
  const ihdr = Buffer.alloc(13)
  ihdr.writeUInt32BE(size, 0)
  ihdr.writeUInt32BE(size, 4)
  ihdr[8] = 8 // bit depth
  ihdr[9] = 6 // RGBA
  const raw = Buffer.alloc(size * (size * 4 + 1))
  for (let y = 0; y < size; y++) {
    raw[y * (size * 4 + 1)] = 0 // filter: none
    pixels.copy(raw, y * (size * 4 + 1) + 1, y * size * 4, (y + 1) * size * 4)
  }
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk('IHDR', ihdr),
    chunk('IDAT', deflateSync(raw, { level: 9 })),
    chunk('IEND', Buffer.alloc(0)),
  ])
}

// logo.png: the "No codes yet" picture in the app (192 px, drawn at 96). icon-128.png: the
// launcher icon (manifest "icon"), see bandapp/README.md "Screen sizes".
for (const [name, size] of [['logo.png', 192], ['icon-128.png', 128]]) {
  const png = render(size)
  const out = new URL('../src/common/' + name, import.meta.url).pathname
  writeFileSync(out, png)
  console.log('ok', out, png.length, 'bytes')
}
