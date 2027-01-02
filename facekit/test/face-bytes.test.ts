// The exact bytes of packed faces. The band is picky about the layout, so a change that isn't meant to alter face files
// must leave every hash here alone. After an intended change, build the examples and try them on a device, then update
// the hashes from the failure output. Pictures are made from integers here: no browser, font or image library is
// involved (the GIF is only decoded), so the bytes are the same on every machine.
import { createHash } from 'node:crypto'
import { readFile } from 'node:fs/promises'
import path from 'node:path'
import { describe, expect, it } from 'vitest'
import { readAnimatedImage } from '../src/compile/html.ts'
import { inspectFace } from '../src/format/binary.ts'
import type { RgbaImage } from '../src/format/image.ts'
import { APP_IDS, packFace, packMultiStyle, type FaceElement, type PackedFile, type StyleInput } from '../src/format/pack.ts'
import { TARGETS, type Target } from '../src/targets.ts'

const FIXTURES = path.resolve(import.meta.dirname, 'fixtures')
const ID = '712345678'
const NAME = 'Pinned é'

type Pixel = [number, number, number, number]
const draw = (width: number, height: number, pixel: (x: number, y: number, i: number) => Pixel): RgbaImage => {
  const rgba = new Uint8Array(width * height * 4)
  for (let i = 0; i < width * height; i++) rgba.set(pixel(i % width, Math.floor(i / width), i), i * 4)
  return { rgba, width, height }
}
/** Pixels from 256 colours in no order (a linear congruential generator): palette pixels that RLE can't shorten. */
const noise = (width: number, height: number, seed: number) => {
  let s = seed
  return draw(width, height, () => {
    s = (Math.imul(s, 1103515245) + 12345) >>> 0
    const c = (s >>> 16) & 0xff
    return [c, (c * 3) & 0xff, (c * 5) & 0xff, 255]
  })
}
/** A box inside a clear border whose hidden colours differ, half of it see-through. */
const padded = (width: number, height: number, tint: number) => draw(width, height, (x, y) =>
  (x < 3 || y < 2 || x >= width - 4 || y >= height - 5 ? [x * 9 & 0xff, y * 7, tint, 0] : [tint, 200, (y >> 2) * 40 & 0xff, x < width / 2 ? 255 : 128]))
/** More than 256 colours, each in a run of 8 pixels. */
const runs = (width: number, height: number, tint: number) => draw(width, height, (_, __, i) => [(i >> 3) & 0xff, i >> 11, tint, 255])
const solid = (width: number, height: number, pixel: Pixel) => draw(width, height, () => pixel)

type Images = Record<string, RgbaImage>
const names = (prefix: string, count: number) => Array.from({ length: count }, (_, i) => `${prefix}${i}`)
const frames = (prefix: string, count: number, frame: (i: number) => RgbaImage): Images => Object.fromEntries(names(prefix, count).map((name, i) => [name, frame(i)]))

const pictures = (target: Target, seed: number): Images => ({
  preview: draw(target.width, target.height, (x, y) => [x & 0xff, (y >> 1) & 0xff, seed, 255]),
  background: draw(target.width, target.height, (x, y) => (x + y < 20 ? [9, 9, 9, 0] : [(x >> 2) + seed, (y >> 2) & 0xff, 40, 255])),
  // `twin` and `twins` have the bytes of `badge` and `icons` under other names.
  badge: padded(40, 30, 90), twin: padded(40, 30, 90), noise: noise(64, 48, 7), runs: runs(72, 40, 60),
  small: solid(10, 10, [10, 20, 30, 255]), dot: solid(1, 1, [200, 20, 30, 255]), clear: solid(60, 40, [5, 6, 7, 0]), hidden: solid(1, 1, [1, 2, 3, 0]),
  hand: draw(8, 60, (x, y) => (y < 30 ? [255, 255, 255, 255 - x * 20] : [0, 0, 0, 0])),
  full: draw(100, 100, (x, y) => [255, x, y, 255]), empty: solid(100, 100, [30, 30, 30, 255]),
  line: solid(160, 10, [0, 255, 0, 255]), track: solid(160, 10, [0, 40, 0, 255]),
  unit: padded(18, 24, 200), frame: draw(90, 60, (x, y) => (x < 3 || y < 3 || x > 86 || y > 56 ? [13, 133, 255, 255] : [0, 0, 0, 0])),
  ...frames('digit', 11, (i) => padded(16, 24, 20 * i)),
  ...frames('icon', 4, (i) => padded(30, 26, 50 * i)), ...frames('twins', 4, (i) => padded(30, 26, 50 * i)),
  ...frames('static', 3, (i) => noise(40, 40, i + 1)), ...frames('rainbow', 3, (i) => runs(60, 40, i)),
  ...frames('block', 3, (i) => solid(9, 9, [80 * i, 10, 10, 255])), ...frames('pixel', 2, (i) => solid(1, 1, [i * 255, 1, 2, 255])),
})

const image = (name: string, x = 0, y = 0): FaceElement => ({ type: 'image', x, y, image: name })
const number = (dataSrc: string, x: number, y: number, more: Partial<FaceElement> = {}): FaceElement =>
  ({ type: 'number', x, y, dataSrc, imageList: names('digit', 11), showCount: 3, align: 1, spacing: -2, showZero: false, ...more })
const list = (dataSrc: string, prefix: string, values: number[], x: number, y: number): FaceElement =>
  ({ type: 'list', x, y, dataSrc, imageList: names(prefix, values.length), imageIndexList: values })

const parts: FaceElement[] = [
  image('background'), image('badge', 12, 40), image('twin', -6, 90), image('noise', 60, 60), image('runs', 70, 120), image('small', 5, 5), image('dot', 100, 9), image('clear', 20, 20), image('hidden', 30, 30),
  number('0821', 20, 200, { showCount: 5, image: 'unit' }), number('0811', 150, 240, { showCount: 2, align: 0, spacing: 3, showZero: true }), number('1011', 90, 240, { showCount: 2, align: 2 }),
  list('0841', 'icon', [0, 25, 50, 75], 30, 280), list('2031', 'twins', [-40, -1, 0, 2147483647], 90, 280), list('0841', 'static', [0, 1, 2], 10, 320),
  list('0841', 'rainbow', [0, 1, 2], 60, 320), list('0841', 'block', [0, 1, 2], 130, 320), list('0841', 'pixel', [0, 1], 150, 320),
  { type: 'pointer', x: 102, y: 230, dataSrc: '1011', image: 'hand', pivotX: 4, pivotY: 30, valueStart: 0, valueEnd: 60, angleStart: 0, angleEnd: 360 },
  { type: 'pointer', x: 102, y: 230, dataSrc: '0841', image: 'hand', pivotX: 4, pivotY: 30, valueStart: -10, valueEnd: 100, angleStart: -120, angleEnd: 120 },
  { type: 'arc', x: 50, y: 150, dataSrc: '0841', image: 'full', background: 'empty', pivotX: 50, pivotY: 50, valueStart: 0, valueEnd: 100, angleStart: 30, angleEnd: -270, barRadius: 45, barWidth: 10 },
  { type: 'bar', x: 20, y: 400, dataSrc: '0841', image: 'line', background: 'track', startX: 0, startY: 5, endX: 160, endY: 5, valueStart: 5, valueEnd: 95, barWidth: 10 },
  { type: 'group', x: 20, y: 30, width: 60, height: 40, tapApp: APP_IDS.weather, children: [image('clear')] },
  { type: 'group', x: 10, y: 430, width: 180, height: 30, flex: { justify: 'center', gap: 4 }, children: [number('0821', 7, 7), image('badge', 3, 3), list('0841', 'icon', [0, 25, 50, 75], 0, 0)] },
  { type: 'group', x: 10, y: 460, width: 180, height: 30, flex: { justify: 'end', gap: -3 }, children: [image('small'), image('dot')] },
]
const alwaysOn: FaceElement[] = [image('hidden'), number('0811', 40, 200, { showCount: 2, showZero: true }), image('badge', 50, 300)]
const BLANK: FaceElement[] = [image('dot')]

interface Look { name?: string; normal: FaceElement[]; aod?: FaceElement[]; seed?: number; files?: PackedFile[]; images?: Images }
const style = (target: Target, look: Look): StyleInput => {
  const images = { ...pictures(target, look.seed ?? 20), ...look.images }
  const load = async (name: string) => {
    const found = images[name]
    if (!found) throw new Error(`no picture "${name}"`)
    return found
  }
  return {
    name: look.name ?? 'Default',
    definition: { name: NAME, id: ID, previewImg: 'preview', elementsNormal: look.normal, elementsAod: look.aod ?? [], ...(look.files ? { files: look.files } : {}) },
    images: { normal: load, aod: load },
  }
}

interface Settings { compress?: boolean; smallPreview?: boolean; share?: boolean }
/** Packs the way `facekit build` does for the target. */
const pack = (target: Target, looks: Look[], { compress = true, smallPreview = true, share = true }: Settings = {}): Promise<Uint8Array> => {
  const options = {
    ...(smallPreview ? { preview: { ...target.preview, colors: 256, dither: true } } : {}),
    ...(share ? { dedupeAcrossRecords: true } : {}),
    ...(target.paletteOnly ? { image: { paletteOnly: true } } : {}),
  }
  const named = { oneBasedSingles: true, indexedPreviews: true } as const
  if (target.records === 'named') return packMultiStyle(ID, NAME, looks.map((l) => style(target, l)), compress, { ...named, records: 'device', ...options })
  if (looks.length === 1 && !looks[0]!.normal.some((e) => e.type === 'slot')) {
    const { definition, images } = style(target, looks[0]!)
    return packFace(definition, images, compress, options)
  }
  return packMultiStyle(ID, NAME, looks.map((l) => style(target, { ...l, aod: l.aod ?? BLANK })), compress, { ...named, ...options })
}

const looks = (aod?: FaceElement[]): Look[] => [
  { name: 'Green', normal: parts, aod, seed: 20 },
  { name: 'Éclair', normal: parts.slice(0, 14), aod, seed: 60 },
  { name: 'Green again', normal: parts, aod, seed: 20 },
]

const animation = async (): Promise<Look[]> => {
  const gif = await readAnimatedImage(path.join(FIXTURES, 'four-frames.gif'), 1, 255)
  const images = Object.fromEntries(gif.frames.map((frame, i) => [`gif${i}`, frame]))
  return [{ normal: [image('background'), { type: 'animation', x: 40, y: 50, imageList: Object.keys(images), animInterval: gif.delays[0], animRepeat: gif.loop }], aod: alwaysOn, images }]
}

const slots: Look[] = [{
  normal: [image('background'), {
    type: 'slot', x: 30, y: 100, width: 90, height: 60,
    options: [
      { name: 'Steps', icon: 'badge', editFrame: 'frame', tapApp: APP_IDS.activities, children: [number('0821', 10, 20, { image: 'unit' })] },
      { name: 'Pictures and a name too long for the band', icon: 'noise', editFrame: 'frame', children: [image('twin', 2, 3), list('0841', 'icon', [0, 25, 50, 75], 40, 4)] },
    ],
  }],
}]

const lua = async (mode: 'face' | 'app'): Promise<Look[]> => {
  const [folder, entry] = mode === 'face' ? ['lua-face', 'main.lua'] : ['lua-app', 'game.lua']
  const files = await Promise.all([entry!, ...(mode === 'app' ? ['best.txt'] : [])].map(async (f) => ({ name: `_lua/${f}`, body: new Uint8Array(await readFile(path.join(FIXTURES, folder!, 'lua', f))) })))
  const script = files[0]!.name
  const element: FaceElement = mode === 'face'
    ? { type: 'lua', x: 0, y: 0, script }
    : { type: 'group', x: 40, y: 400, width: 60, height: 40, script, children: [image('clear')] }
  return [{ normal: [image('background'), element, number('0841', 80, 200)], files }]
}

/** Every face, for the targets that can have it, and the SHA-256 of what is packed. */
const FACES: Record<string, { pack: (target: Target) => Promise<Uint8Array>; targets?: string[]; sha256: Record<string, string> }> = {
  'one style': {
    pack: (t) => pack(t, [{ normal: parts }]),
    sha256: {
      'band-212x520': 'f1111c1bc4f6c758c1d312f0c28bb537207eccbf22ac3aba8b0d34520dbb4354',
      'band-192x490': '661b46da9ff1427cc487719d81083fd872f8d6fe119a820f05dccc60f598f249',
      'band-336x480': '2ac4bead358047426b6a9eab380193f8533605d9dc6703b3aca180e670af5ec1',
      'watch-432x514': 'cc29a4c7e74f663948836dd9c3fd5dec2c3b015889c1d85635fdf169e97ee535',
    },
  },
  'one style, always-on': {
    pack: (t) => pack(t, [{ normal: parts, aod: alwaysOn }]),
    sha256: {
      'band-212x520': '017c8c36da53a16ccf4d8ff927236b2e454eb5eb7ae9d22f702945f83b491daa',
      'band-192x490': '2669724f6f8cf7d1f129c37eb5b8073e3d87d2f872098bea72c5b801e3a0f6b9',
      'band-336x480': '6a6a115c0c844fa68dc022018dcaab5bb9a33f0cbf1f8af6d7eef12d697b8980',
      'watch-432x514': '710d82ff8ac7fbe98c97b55cd4e8ea10694c71bcf5f62c11ce00860b69c8c491',
    },
  },
  'one style, always-on screen the same': {
    pack: (t) => pack(t, [{ normal: parts, aod: parts }]),
    sha256: {
      'band-212x520': '4cb00dc43b6ef0be0344d12693dc229e9e69f0eac3f0bbe47c6712c11b472084',
      'band-192x490': '7fb690773c6925f626e688e1fa734effe4df939b821f2be8d12d5233bddea6df',
      'band-336x480': 'ea4a312adc4b05f50fdc7600850ca5d58c7ceba298b2d6500b1d53c10303fc98',
      'watch-432x514': '223553676482e97700a48660a55d2efb58df673e080c527078b7ea10493781ad',
    },
  },
  'one style, nothing shared, full preview': {
    pack: (t) => pack(t, [{ normal: parts, aod: alwaysOn }], { share: false, smallPreview: false }),
    sha256: {
      'band-212x520': 'fa24d86638c3160b8a88f7af26b82cc198c7e57229e28f846c365f26df51d820',
      'band-192x490': '7a53fe2775402e8aa313b5037df288cc24438d6aa5116bf98db647102256f15e',
      'band-336x480': '7db190d8e204d82c88821f5b06a1661fc67099a80cfc65316491fb8ae0c74a44',
      'watch-432x514': 'e35365764050769ab7225abc589ae449f966b068264ba7a7548a315602d1c4a9',
    },
  },
  'one style, uncompressed': {
    pack: (t) => pack(t, [{ normal: parts, aod: alwaysOn }], { compress: false }),
    sha256: {
      'band-212x520': 'adc3761e5daedf302a49b9d17ce8fffdb5b8ed07cbeb72f841149c217cdc3d3b',
      'band-192x490': '7f191824a4625de5506e557799c9b98c3edc2859e0c6560a408bc018dcc64550',
      'band-336x480': 'af96f40daed45eb623b5542d01a91daae01e64c5e5e4f5ce535b0bc1f77359e2',
      'watch-432x514': '9b536d1148f95903fba3636d23017af9dd32d29ca0d7482f2a86cf8d9d72698a',
    },
  },
  'three styles': {
    pack: (t) => pack(t, looks()),
    sha256: {
      'band-212x520': 'e7497fd72187e39ec4f6e76c0036807a65bbcdfe4d9fee5a7d5b401abdc5f1b2',
      'band-192x490': 'f5b57aa471e358b152b385b89abb9a54f96d7151c953d5e3d4eb0adcba532fee',
      'band-336x480': '6dacc831b4ad918c6e061d4b11a3f246aafa823328de648109368c8a5054a767',
      'watch-432x514': '291438757469e9ed2763c36ce618942e330af852ba044ed249d638f6bec17243',
    },
  },
  'three styles, always-on': {
    pack: (t) => pack(t, looks(alwaysOn)),
    sha256: {
      'band-212x520': 'c4abf84b68108ae9622f569afec4fcf239189b491dc5b897ef0d02a7e5ff71ec',
      'band-192x490': 'fd2f26d0e80e703dfe3fd6334bbf474019ce02577a36b096c4621452664e7f2a',
      'band-336x480': '588229d028d03302bcf91386b72bfb61091c0e024e6b2be21c9976c85913411c',
      'watch-432x514': '046b2ab8c7ea9108cbd25afe5e3da0c424a5f94c1e51a9fe711549829636812a',
    },
  },
  'three styles, nothing shared, full preview': {
    pack: (t) => pack(t, looks(alwaysOn), { share: false, smallPreview: false }),
    sha256: {
      'band-212x520': '6a3739a953e41480c267ed240f2971164fd56ffa014646aa653ec7101c246882',
      'band-192x490': '88a9fe0a851dd2fa692230ada1cab8916b738571ea2b7cae26324527fcbdae16',
      'band-336x480': 'e4838cf55b3f0b0896280408ba853888d76cf389378d83118aac3785bbecee6f',
      'watch-432x514': 'c35bc7401a9c00b72fef0d064416fd74d3d930d9a4aaf4032208b7e0c30fe0bb',
    },
  },
  'animation from a GIF': {
    pack: async (t) => pack(t, await animation()),
    sha256: {
      'band-212x520': '3d72c764fd47c69b3c92952f7cf33d56907360a32a528018d2560e763b6e9e54',
      'band-192x490': '508619328a71c81e3388cf585c25e13c83dc55df17672ad05df76f8af958a7aa',
      'band-336x480': 'a9aaf83bb0aabbac1a7801346c4400920a885561c02f688a2bd30987f604b248',
      'watch-432x514': '057d4862d7c8b049a758bd5916ed2dcaa5a561324b212c4eae91db9302e0150d',
    },
  },
  'editable slot': {
    pack: (t) => pack(t, slots),
    sha256: {
      'band-212x520': 'c10559267ad467051f19ba2cf50fa786fe69dbf0ac038de2a3ef5f1cec5b43cd',
      'band-192x490': '7be6d4b0e01e0e142392dc77ba180448e5ff15eae56028fc599d20ad25ff286d',
      'band-336x480': 'c2746e52a1ffe75cde17152a8a07c91877a6a7024560ca94fedb9bc674bc3504',
      'watch-432x514': '3279b5806a3287516938e1b68d3b5fd6dee99385cb4001350a11b3df04357086',
    },
  },
  'Lua face': {
    pack: async (t) => pack(t, await lua('face')),
    targets: ['band-212x520', 'band11-212x520'],
    sha256: {
      'band-212x520': '3e1ee476b85bb81fa845c9af14002a13205bdc3d1e60b8540ca8cd6ec93ddab9',
    },
  },
  'Lua app': {
    pack: async (t) => pack(t, await lua('app')),
    targets: ['band-212x520', 'band11-212x520'],
    sha256: {
      'band-212x520': '3a4682ed6c1b65be70b26321fd7b356ffb9d8282b80c610ffa8711b5b3328c6d',
    },
  },
}

describe('packed bytes', () => {
  for (const [name, face] of Object.entries(FACES)) {
    it(`stay the same: ${name}`, async () => {
      const packed: Record<string, string> = {}
      for (const target of TARGETS.filter((t) => !face.targets || face.targets.includes(t.id))) {
        packed[target.id] = createHash('sha256').update(await face.pack(target)).digest('hex')
      }
      // The two 212×520 targets use the same binary format. Slot sizing happens before packing.
      expect(packed).toEqual({ ...face.sha256, 'band11-212x520': face.sha256['band-212x520'] })
    })
  }

  it('cover every way an image or image list is stored', async () => {
    const stored = async (target: Target) => {
      const bin = await pack(target, [{ normal: parts }])
      const images = inspectFace(bin).faces[0]!.definitions.filter((d) => d.type === 2 || d.type === 3)
      return [...new Set(images.map((d) => `${d.type === 2 ? 'image' : 'list'} ${bin[d.offset] === 0x10 ? 'palette' : '32-bit'} ${bin[d.offset + (d.type === 2 ? 1 : 2)] === 4 ? 'RLE' : 'raw'}`))].sort()
    }
    expect(await stored(TARGETS[0]!)).toEqual(['image', 'list'].flatMap((k) => ['32-bit RLE', '32-bit raw', 'palette RLE', 'palette raw'].map((s) => `${k} ${s}`)))
    expect(await stored(TARGETS[1]!)).toEqual(['image palette RLE', 'list palette RLE'])
  })
})
