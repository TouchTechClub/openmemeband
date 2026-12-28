// A single self-contained preview.html: the decoded face drawn in a device frame, with target and style switchers and
// sliders. It draws from the built file's own images with the same rules as the device, so what you see is what installs.
import { createHash } from 'node:crypto'
import type { RgbaImage } from '../format/image.ts'
import { DEFAULT_SIMULATION, EXTRA_DEFAULTS, WEATHER } from '../format/sources.ts'
import { toPng } from '../compile/colours.ts'
import type { DrawElement } from './draw.ts'
import type { DecodedFace } from './decode.ts'
import { cornerRadius, DEFAULT_TARGET_ID, targetById, type ScreenGeometry } from '../targets.ts'

/** One built target to show: its face file, decoded, and the screen it is for. */
export interface PreviewTarget {
  id: string
  /** Shown on the target switcher, e.g. the device names. */
  label: string
  screen: ScreenGeometry
  face: DecodedFace
}

/** preview.html for one face (the Band 10's screen) or for several targets of one face, with a switcher. */
export async function previewHtml(input: DecodedFace | PreviewTarget[]): Promise<string> {
  const targets: PreviewTarget[] = Array.isArray(input)
    ? input
    : [{ id: DEFAULT_TARGET_ID, label: targetById(DEFAULT_TARGET_ID).devices.join(', '), screen: targetById(DEFAULT_TARGET_ID), face: input }]
  if (!targets.length) throw new Error('Nothing to preview')
  const face = targets[0]!.face
  const urls: string[] = []
  const index = new Map<string, number>()
  const ref = async (img: RgbaImage): Promise<number> => {
    const key = createHash('sha1').update(img.rgba).update(`${img.width}x${img.height}`).digest('hex')
    let i = index.get(key)
    if (i === undefined) {
      i = urls.length
      urls.push('')
      index.set(key, i)
      urls[i] = `data:image/png;base64,${(await toPng(img)).toString('base64')}`
    }
    return i
  }
  const encodeOne = async (el: DrawElement): Promise<Record<string, unknown>> => {
    if (el.kind === 'image') return { k: 'i', x: el.x, y: el.y, img: await ref(el.image) }
    if (el.kind === 'animation') return { k: 'm', x: el.x, y: el.y, imgs: await Promise.all(el.frames.map(ref)), iv: Math.max(1, el.intervalMs), rep: el.repeat }
    if (el.kind === 'list') return { k: 'l', x: el.x, y: el.y, src: el.source, values: el.values, imgs: await Promise.all(el.frames.map(ref)) }
    if (el.kind === 'hand') {
      return {
        k: 'h', x: el.x, y: el.y, src: el.source, img: await ref(el.image), px: el.pivotX, py: el.pivotY,
        v0: el.valueStart, v1: el.valueEnd, a0: el.angleStart, a1: el.angleEnd,
      }
    }
    if (el.kind === 'arc') {
      return {
        k: 'a', x: el.x, y: el.y, src: el.source, img: await ref(el.image), bg: await ref(el.background), px: el.pivotX, py: el.pivotY,
        v0: el.valueStart, v1: el.valueEnd, a0: el.angleStart, a1: el.angleEnd,
      }
    }
    if (el.kind === 'bar') {
      return {
        k: 'b', x: el.x, y: el.y, src: el.source, img: await ref(el.image), bg: await ref(el.background),
        v0: el.valueStart, v1: el.valueEnd, sx: el.startX, sy: el.startY, ex: el.endX, ey: el.endY,
      }
    }
    if (el.kind === 'slot') {
      return {
        k: 's', x: el.x, y: el.y, w: el.width, h: el.height,
        opts: await Promise.all(el.options.map(async (o) => ({ name: o.name, kids: await Promise.all(o.children.map(encodeOne)) }))),
      }
    }
    if (el.kind === 'lua') {
      // What the script drew for the default simulation, if the caller ran it; it doesn't follow the controls.
      return el.image ? { k: 'i', x: el.x, y: el.y, img: await ref(el.image) } : { k: 'g', x: el.x, y: el.y, w: 0, h: 0, flex: null, kids: [] }
    }
    if (el.kind === 'group') {
      return { k: 'g', x: el.x, y: el.y, w: el.width, h: el.height, flex: el.flex ?? null, kids: await Promise.all(el.children.map(encodeOne)) }
    }
    return {
      k: 'n', x: el.x, y: el.y, src: el.source, digits: el.digits, align: el.align, zero: el.leadingZero, spacing: el.spacing,
      imgs: await Promise.all(el.glyphs.map(ref)), unit: el.unit ? await ref(el.unit) : null,
    }
  }
  const encode = async (els: DrawElement[] | null) => els === null ? null : Promise.all(els.map(encodeOne))
  const list = []
  for (const t of targets) {
    const styles = []
    for (const s of t.face.styles) styles.push({ name: s.name, normal: await encode(s.normal), aod: await encode(s.aod) })
    list.push({ id: t.id, label: t.label, w: t.screen.width, h: t.screen.height, r: cornerRadius(t.screen), styles })
  }
  const data = JSON.stringify({ name: face.name, id: face.id, targets: list, urls, sim: { ...DEFAULT_SIMULATION, ...EXTRA_DEFAULTS }, weather: WEATHER })
  // The name and the data go into separate parts of the page, so neither can be mistaken for the other's placeholder.
  // `<` only occurs inside JSON strings, where \u003c keeps "</script>" or "<!--" in a name from ending the script.
  const [head, tail] = TEMPLATE.split('/*DATA*/null') as [string, string]
  return head.replaceAll('%NAME%', () => escapeHtml(face.name)) + data.replaceAll('<', '\\u003c') + tail
}

function escapeHtml(s: string): string {
  return s.replaceAll('&', '&amp;').replaceAll('<', '&lt;').replaceAll('>', '&gt;')
}

const TEMPLATE = `<!doctype html>
<html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">
<title>%NAME% · preview</title>
<style>
:root{color-scheme:dark;--bg:#111214;--panel:#1b1c20;--line:#2c2e35;--text:#e8e9ec;--muted:#9a9ea8;--accent:#7fd4ff}
*{box-sizing:border-box}
body{margin:0;background:var(--bg);color:var(--text);font:14px/1.4 system-ui,sans-serif}
main{display:flex;flex-wrap:wrap;gap:32px;padding:24px;justify-content:center}
.band{align-self:flex-start;padding:22px 16px;border-radius:140px;background:linear-gradient(160deg,#3a3c42,#1d1e22);box-shadow:0 20px 60px #0009,inset 0 0 0 2px #4a4d55}
canvas{display:block;background:#000;image-rendering:pixelated}
.panel{background:var(--panel);border:1px solid var(--line);border-radius:14px;padding:18px;min-width:280px;max-width:360px;display:flex;flex-direction:column;gap:12px;align-self:flex-start}
h1{font-size:18px;margin:0}
.muted{color:var(--muted);font-size:12px}
label{display:grid;grid-template-columns:110px 1fr 52px;gap:8px;align-items:center}
label.row{grid-template-columns:110px 1fr}
input[type=range]{width:100%}
select,input[type=datetime-local]{width:100%;background:#0d0e10;color:var(--text);border:1px solid var(--line);border-radius:8px;padding:6px}
.out{text-align:right;color:var(--muted);font-variant-numeric:tabular-nums}
.chips{display:flex;flex-wrap:wrap;gap:6px}
.chips button{background:#0d0e10;color:var(--text);border:1px solid var(--line);border-radius:999px;padding:5px 12px;cursor:pointer}
.chips button.on{border-color:var(--accent);color:var(--accent)}
</style></head><body>
<main>
<div class="band" id="frame"><canvas id="c"></canvas></div>
<div class="panel">
<div><h1 id="title"></h1><div class="muted" id="sub"></div></div>
<div class="chips" id="targets"></div>
<div class="chips" id="styles"></div>
<label class="row"><span>Screen</span><select id="screen"><option value="normal">Normal</option><option value="aod">Always-on</option></select></label>
<label class="row"><span>Time</span><input type="datetime-local" id="time" step="60"></label>
<label class="row"><span>Band clock</span><select id="h12"><option value="0">24-hour</option><option value="1">12-hour</option></select></label>
<div id="sliders"></div>
<label class="row"><span>Weather</span><select id="weather"></select></label>
<label class="row" id="slotrow" hidden><span>Slots show</span><select id="slot"></select></label>
<div class="chips" id="replay" hidden><button>Replay animation</button></div>
<label class="row"><span>Zoom</span><select id="zoom"><option value="1">1×</option><option value="2">2×</option></select></label>
<div class="muted">Drawn from the built face file with the band's own rules: frames pick the exact value or the closest lower one; numbers use the packed digit images.</div>
</div>
</main>
<script>
const D = /*DATA*/null;
const imgs = D.urls.map((u) => { const i = new Image(); i.src = u; return i; });
const sim = Object.assign({}, D.sim);
let style = 0, target = 0, zoom = 1;
const T = () => D.targets[target];
const SL = [['battery','Battery',0,100],['steps','Steps',0,99999],['calories','Calories',0,9999],['heartRate','Heart rate',0,220],['sleepHours','Hours slept',0,14],['temperature','Temperature',-40,50],['stress','Stress',0,100]];
const $ = (id) => document.getElementById(id);
$('title').textContent = D.name;
function sub() { $('sub').textContent = 'ID ' + D.id + ' · ' + T().styles.length + (T().styles.length > 1 ? ' styles' : ' style') + ' · ' + T().w + '×' + T().h + ' · ' + T().label; }
function size() {
  const c = $('c'), t = T(); c.width = t.w; c.height = t.h;
  c.style.width = t.w * zoom + 'px'; c.style.height = t.h * zoom + 'px'; c.style.borderRadius = t.r * zoom + 'px';
  $('frame').style.borderRadius = (t.r * zoom + 18) + 'px';
}
function styleChips() {
  $('styles').innerHTML = '';
  T().styles.forEach((s, i) => { const b = document.createElement('button'); b.textContent = s.name; b.onclick = () => { style = i; slotChoices(); animStart = performance.now(); draw(); }; $('styles').appendChild(b); });
  $('screen').disabled = !T().styles.some((s) => s.aod);
}
if (D.targets.length > 1) D.targets.forEach((t, i) => {
  const b = document.createElement('button'); b.textContent = t.id; b.title = t.label;
  b.onclick = () => { target = i; style = Math.min(style, T().styles.length - 1); styleChips(); slotChoices(); size(); sub(); animStart = performance.now(); draw(); };
  $('targets').appendChild(b);
});
styleChips(); size(); sub();
for (const [k, label, min, max] of SL) {
  const l = document.createElement('label'); l.innerHTML = '<span>' + label + '</span><input type="range" min="' + min + '" max="' + max + '"><span class="out"></span>';
  const r = l.querySelector('input'), o = l.querySelector('.out'); r.value = sim[k]; o.textContent = sim[k];
  r.oninput = () => { sim[k] = Number(r.value); o.textContent = r.value; draw(); }; $('sliders').appendChild(l);
}
for (const [code, name] of Object.entries(D.weather)) { const o = document.createElement('option'); o.value = code; o.textContent = code + ' · ' + name; if (Number(code) === sim.weather) o.selected = true; $('weather').appendChild(o); }
$('weather').onchange = (e) => { sim.weather = Number(e.target.value); draw(); };
$('time').value = sim.time.slice(0, 16); $('time').oninput = (e) => { sim.time = e.target.value + ':00'; draw(); };
$('h12').onchange = (e) => { sim.hour12 = e.target.value === '1'; draw(); };
// The slot picker lists the shown style's slots: option i of every slot, as "Steps / Date".
function slotChoices() {
  const names = [], st = T().styles[style];
  for (const e of [...st.normal, ...(st.aod || [])]) if (e.k === 's') e.opts.forEach((o, i) => { names[i] = names[i] ? names[i] + ' / ' + o.name : o.name; });
  $('slot').innerHTML = '';
  $('slotrow').hidden = !names.length;
  names.forEach((n, i) => { const o = document.createElement('option'); o.value = i; o.textContent = (i === 0 ? 'Default: ' : 'Option ' + (i + 1) + ': ') + n; $('slot').appendChild(o); });
  sim.slotOption = Math.min(sim.slotOption, Math.max(0, names.length - 1)); $('slot').value = String(sim.slotOption);
}
sim.slotOption = 0; slotChoices(); $('slot').onchange = (e) => { sim.slotOption = Number(e.target.value); draw(); };
$('screen').onchange = draw; $('zoom').onchange = (e) => { zoom = Number(e.target.value); size(); draw(); };
function value(src) {
  const d = new Date(sim.time), h = d.getHours();
  switch (src) {
    case 'hour': return sim.hour12 ? (h % 12 === 0 ? 12 : h % 12) : h;
    case 'minute': return d.getMinutes(); case 'second': return d.getSeconds(); case 'amPm': return h >= 12 ? 1 : 0;
    case 'hourTens': return Math.floor(value('hour') / 10); case 'hourOnes': return value('hour') % 10;
    case 'minuteTens': return Math.floor(d.getMinutes() / 10); case 'minuteOnes': return d.getMinutes() % 10;
    case 'day': return d.getDate(); case 'weekday': return d.getDay(); case 'month': return d.getMonth() + 1; case 'year': return d.getFullYear();
    case 'stepPercent': return Math.min(100, Math.round(sim.steps / Math.max(1, sim.stepGoal) * 100));
    case 'caloriePercent': return Math.min(100, Math.round(sim.calories / Math.max(1, sim.calorieGoal) * 100));
    case 'bluetooth': case 'dnd': case 'locked': return Number(sim[src]);
    case 'hour12': return h % 12 === 0 ? 12 : h % 12; case 'is24h': return sim.hour12 ? 0 : 1;
    case 'secondTens': return Math.floor(d.getSeconds() / 10); case 'secondOnes': return d.getSeconds() % 10;
    case 'dayTens': return Math.floor(d.getDate() / 10); case 'dayOnes': return d.getDate() % 10;
    default: return sim[src] ?? 0;
  }
}
function pick(values, v) { let best = -1; for (let i = 0; i < values.length; i++) { if (values[i] === v) return i; if (values[i] <= v && (best < 0 || values[i] > values[best])) best = i; } return best < 0 ? 0 : best; }
function fmt(v, digits, zero) { const neg = v < 0, a = String(Math.abs(Math.trunc(v))), p = zero ? a.padStart(digits, '0') : a; return (neg ? '-' : '') + p.slice(-digits); }
function share(e) { return e.v1 === e.v0 ? 0 : Math.min(1, Math.max(0, (value(e.src) - e.v0) / (e.v1 - e.v0))); }
function digitsOf(e) { return [...fmt(value(e.src), e.digits, e.zero)].map((ch) => imgs[e.imgs[ch === '-' ? 10 : Number(ch)]]); }
function widthOf(e) {
  if (e.k === 'i' || e.k === 'h' || e.k === 'a' || e.k === 'b') return imgs[e.img].width;
  if (e.k === 'm') return imgs[e.imgs[0]].width;
  if (e.k === 'l') return imgs[e.imgs[pick(e.values, value(e.src))]].width;
  if (e.k === 'g') return e.w;
  const g = digitsOf(e), w = g.reduce((t, i) => t + i.width, 0);
  return e.unit === null ? w + Math.max(0, g.length - 1) * e.spacing : w + g.length * e.spacing + imgs[e.unit].width;
}
function heightOf(e) {
  if (e.k === 'l' || e.k === 'n' || e.k === 'm') return imgs[e.imgs[0]].height;
  if (e.k === 'g') return e.h;
  return imgs[e.img].height;
}
let animStart = performance.now();
function animFrame(e) {
  const n = e.imgs.length, step = Math.floor((performance.now() - animStart) / e.iv);
  return e.rep > 0 && step >= n * e.rep ? n - 1 : step % n;
}
function drawEl(c, e) {
  if (e.k === 'i') c.drawImage(imgs[e.img], e.x, e.y);
  else if (e.k === 'm') c.drawImage(imgs[e.imgs[animFrame(e)]], e.x, e.y);
  else if (e.k === 'l') c.drawImage(imgs[e.imgs[pick(e.values, value(e.src))]], e.x, e.y);
  else if (e.k === 'h') {
    const d = new Date(sim.time);
    const v = e.src === 'hour' ? value('hour') + d.getMinutes() / 60 : value(e.src);
    const t = e.v1 === e.v0 ? 0 : Math.min(1, Math.max(0, (v - e.v0) / (e.v1 - e.v0)));
    c.save(); c.translate(e.x + e.px, e.y + e.py); c.rotate((e.a0 + t * (e.a1 - e.a0)) * Math.PI / 180);
    c.drawImage(imgs[e.img], -e.px, -e.py); c.restore();
  } else if (e.k === 'a') {
    c.drawImage(imgs[e.bg], e.x, e.y);
    const sweep = share(e) * (e.a1 - e.a0); if (sweep === 0) return;
    const cx = e.x + e.px, cy = e.y + e.py, r0 = (e.a0 - 90) * Math.PI / 180, r1 = (e.a0 + sweep - 90) * Math.PI / 180;
    c.save(); c.beginPath(); c.moveTo(cx, cy); c.arc(cx, cy, 2000, r0, r1, sweep < 0); c.closePath(); c.clip(); c.drawImage(imgs[e.img], e.x, e.y); c.restore();
  } else if (e.k === 'b') {
    c.drawImage(imgs[e.bg], e.x, e.y);
    const dx = e.ex - e.sx, dy = e.ey - e.sy, len = Math.hypot(dx, dy) || 1, ux = dx / len, uy = dy / len, nx = -uy, ny = ux, L = 4000, t = share(e);
    const px = e.x + e.sx + dx * t, py = e.y + e.sy + dy * t;
    c.save(); c.beginPath(); c.moveTo(px + nx * L, py + ny * L); c.lineTo(px - nx * L, py - ny * L); c.lineTo(px - nx * L - ux * L, py - ny * L - uy * L); c.lineTo(px + nx * L - ux * L, py + ny * L - uy * L); c.closePath(); c.clip();
    c.drawImage(imgs[e.img], e.x, e.y); c.restore();
  } else if (e.k === 's') {
    const o = e.opts[Math.min(sim.slotOption, e.opts.length - 1)];
    if (o) for (const k of o.kids) drawEl(c, k);
  } else if (e.k === 'g') {
    if (!e.flex) { for (const k of e.kids) drawEl(c, k); return; }
    const ws = e.kids.map(widthOf), total = ws.reduce((t, w) => t + w, 0) + Math.max(0, ws.length - 1) * e.flex.gap;
    let x = e.x + (e.flex.justify === 'center' ? (e.w - total) / 2 : e.flex.justify === 'end' ? e.w - total : 0);
    e.kids.forEach((k, i) => { drawEl(c, Object.assign({}, k, { x: Math.round(x), y: Math.round(e.y + (e.h - heightOf(k)) / 2), align: 'left' })); x += ws[i] + e.flex.gap; });
  } else {
    const g = digitsOf(e);
    const w = g.reduce((t, i) => t + i.width, 0) + Math.max(0, g.length - 1) * e.spacing;
    let x = e.x - (e.align === 'center' ? w / 2 : e.align === 'right' ? w : 0);
    for (const i of g) { c.drawImage(i, Math.round(x), e.y); x += i.width + e.spacing; }
    if (e.unit !== null) c.drawImage(imgs[e.unit], Math.round(x), e.y);
  }
}
function draw() {
  document.querySelectorAll('#styles button').forEach((b, i) => b.classList.toggle('on', i === style));
  document.querySelectorAll('#targets button').forEach((b, i) => b.classList.toggle('on', i === target));
  const c = $('c').getContext('2d'); c.globalCompositeOperation = 'source-over'; c.fillStyle = '#000'; c.fillRect(0, 0, T().w, T().h);
  const s = T().styles[style]; const els = $('screen').value === 'aod' && s.aod ? s.aod : s.normal;
  for (const e of els) drawEl(c, e);
}
const hasAnim = D.targets.some((t) => t.styles.some((s) => [...s.normal, ...(s.aod || [])].some((e) => e.k === 'm')));
if (hasAnim) {
  $('replay').hidden = false;
  $('replay').onclick = () => { animStart = performance.now(); };
  $('c').onclick = () => { animStart = performance.now(); };
}
Promise.all(imgs.map((i) => i.decode().catch(() => {}))).then(() => {
  draw();
  if (hasAnim) { const tick = () => { draw(); requestAnimationFrame(tick); }; requestAnimationFrame(tick); }
});
</script></body></html>`
