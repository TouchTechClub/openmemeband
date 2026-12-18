// The page's height in layout px, for capsule screens other than the Band 10's.
//
// Pages are laid out in px of a 212 px wide design (manifest config.designWidth). The framework
// scales every px length by the screen's width / designWidth, so widths fit any band, but a
// screen with a taller shape has more px of height: the Band 10 (212 x 520) is 520 px high, the
// Band 9 (192 x 490) is 490 * 212 / 192 = 541. Pages lay out for DESIGN_H and move what sits at
// the bottom of the pill down by the difference.
//
// The height comes from @system.device getInfo, which isn't confirmed on a band yet: anything
// unexpected (no module, a failure, an exception, sizes that aren't a capsule's) keeps DESIGN_H,
// the Band 10 layout. Round and square screens also keep it.

export const DESIGN_W = 212
export const DESIGN_H = 520

// Capsules only: 2.36 to 2.83 times as high as wide (the Band 9 is 2.55, the Band 10 2.45).
const MIN_H = 500
const MAX_H = 600

/**
 * device: the page's require('@system.device'), or null (the toolkit only maps @system modules
 * inside the app's own folder). Calls onHeight(px) once, and only when the page height isn't
 * DESIGN_H; never on a Band 10.
 */
export function readPageHeight(device, onHeight) {
  if (!device || typeof device.getInfo !== 'function') return
  let done = false
  const got = (d) => {
    if (done) return
    done = true
    if (!d || typeof d !== 'object') return
    const w = Number(d.screenWidth)
    const h = Number(d.screenHeight)
    if (!(w > 0 && h > 0)) return
    const px = Math.round((h * DESIGN_W) / w)
    if (px < MIN_H || px > MAX_H || px === DESIGN_H) return
    try { onHeight(px) } catch (e) {}
  }
  try {
    device.getInfo({ success: got, fail: () => { done = true } })
  } catch (e) {}
}
