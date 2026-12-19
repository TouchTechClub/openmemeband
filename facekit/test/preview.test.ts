// preview.html: the values its controls feed the face, the data it embeds, and its slot picker (in Chromium).
import { existsSync } from 'node:fs'
import { chromium, type Browser } from 'playwright-core'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import { launchBrowser } from '../src/compile/html.ts'
import type { RgbaImage } from '../src/format/image.ts'
import { DEFAULT_SIMULATION, EXTRA_DEFAULTS, SOURCES, sourceValue } from '../src/format/sources.ts'
import type { DecodedFace } from '../src/render/decode.ts'
import type { DrawElement } from '../src/render/draw.ts'
import { previewHtml } from '../src/render/previewHtml.ts'

const haveChromium = !!process.env.FACEKIT_CHROMIUM || existsSync(chromium.executablePath())
const pixel: RgbaImage = { rgba: new Uint8Array([0, 0, 0, 255]), width: 1, height: 1 }

const slot = (names: string[]): DrawElement => ({
  kind: 'slot', x: 10, y: 10, width: 50, height: 50,
  options: names.map((name) => ({ name, icon: pixel, editFrame: pixel, children: [] })),
})
const face = (name: string, styles: { name: string; normal: DrawElement[] }[]): DecodedFace => ({
  id: '712345678', name, images: [], files: [], warnings: [],
  styles: styles.map((s) => ({ ...s, aod: null, preview: null })),
})

/** The page's own value() function, run outside the page. */
function pageValue(html: string, sim: Record<string, unknown>): (src: string) => number {
  const code = /function value\(src\) \{[\s\S]*?\n\}\n/.exec(html)?.[0]
  if (!code) throw new Error('value() not found')
  return new Function('sim', `${code}; return value`)(sim) as (src: string) => number
}

describe('preview page', () => {
  it('feeds every source the value the build draws with', async () => {
    const html = await previewHtml(face('Values', [{ name: 'A', normal: [] }]))
    for (const time of ['2026-07-14T19:47:33', '2026-01-03T00:05:09', '2026-12-31T12:59:59']) {
      for (const hour12 of [false, true]) {
        const sim = { ...DEFAULT_SIMULATION, time, hour12 }
        const value = pageValue(html, { ...sim, ...EXTRA_DEFAULTS })
        for (const source of SOURCES) expect([source.name, value(source.name)]).toEqual([source.name, sourceValue(source.name, sim)])
      }
    }
  })

  it('keeps the face name out of the data and the data out of the title', async () => {
    const name = 'a"%NAME%</script><!--/*DATA*/null'
    const html = await previewHtml(face(name, [{ name: '%NAME%', normal: [] }]))
    const line = /^const D = (.*);$/m.exec(html)?.[1]
    expect(line).toBeDefined()
    expect(line).not.toContain('<')
    const data = JSON.parse(line!) as { name: string; targets: { styles: { name: string }[] }[] }
    expect(data.name).toBe(name)
    expect(data.targets[0]!.styles[0]!.name).toBe('%NAME%')
    expect(html).toContain('<title>a"%NAME%&lt;/script&gt;&lt;!--/*DATA*/null · preview</title>')
    expect(html.match(/<\/script>/g)).toHaveLength(1)
  })
})

describe.skipIf(!haveChromium)('preview page in Chromium', () => {
  let browser: Browser
  beforeAll(async () => { browser = await launchBrowser() })
  afterAll(async () => { await browser?.close() })

  it("lists the shown style's slot options once, not once per style", async () => {
    const html = await previewHtml(face('Slots', [
      { name: 'A', normal: [slot(['Steps', 'Battery']), slot(['Date', 'Weather'])] },
      { name: 'B', normal: [slot(['Steps', 'Battery']), slot(['Date', 'Weather'])] },
      { name: 'C', normal: [] },
    ]))
    const page = await browser.newPage()
    try {
      const errors: string[] = []
      page.on('pageerror', (e) => errors.push(e.message))
      await page.setContent(html, { waitUntil: 'load' })
      const options = () => page.evaluate(() => ({
        hidden: (document.getElementById('slotrow') as HTMLElement).hidden,
        names: [...document.querySelectorAll('#slot option')].map((o) => o.textContent),
      }))
      expect(await options()).toEqual({ hidden: false, names: ['Default: Steps / Date', 'Option 2: Battery / Weather'] })
      await page.click('#styles button:nth-child(3)')
      expect(await options()).toEqual({ hidden: true, names: [] })
      await page.click('#styles button:nth-child(2)')
      expect((await options()).names).toHaveLength(2)
      expect(errors).toEqual([])
    } finally {
      await page.close()
    }
  })
})
