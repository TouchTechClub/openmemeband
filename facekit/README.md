# Facekit

Facekit turns an HTML/CSS design into a Xiaomi Smart Band 10 watch face (`.face`). The same source can also build for other Xiaomi bands and watches that use the same face format (see [Targets](#targets)). It also renders exact previews from the built file and can publish faces to the OpenMemeBand community store.

You design the face as one static 212×520 web page and mark the live parts (time, date, battery, steps…) with `data-omb` attributes. Facekit renders the page in Chromium and splits it into the images the band draws. It then packs them, decodes the packed file again and draws the previews from it, so what you see is what installs.

Facekit is built for AI agents as well as people. [`skill/SKILL.md`](skill/SKILL.md) is the agent workflow, from brief to approved face to an optional publish.

```sh
npx @openmemeband/facekit init my-face      # or bunx; from a checkout: bun src/cli.ts …
npx @openmemeband/facekit build my-face     # → my-face/dist/band-212x520/face.face, previews, sheet.png; dist/report.json
npx @openmemeband/facekit preview my-face   # → my-face/dist/preview.html with sliders
```

To install a face, copy `dist/band-212x520/face.face` (or the folder for your device) to the phone and open OpenMemeBand → **Band → Faces & apps → Install face from file**.

## Requirements

- Node.js 22.18 or later, or Bun.
- Chromium. Facekit uses `FACEKIT_CHROMIUM` if it's set (a path to a Chromium or Chrome binary). Otherwise it uses Playwright's Chromium, which you install with `facekit install-browser`.

## Project layout

```
my-face/
  face.json      metadata + styles (schema/face.schema.json)
  main.html      the normal face, 212×520 (or each target's size with "responsive": true)
  aod.html       optional always-on face: keep it small and mostly black
  assets/        images and fonts the HTML uses, by relative path
  lua/           optional Lua script and its files (see Lua below)
```

`face.json`:

```jsonc
{
  "formatVersion": 1,
  "name": "Glacier Classic",            // up to 40 characters
  "description": "Big clock over a glacier.",
  "author": "Your name",
  "license": "CC-BY-4.0",                // SPDX id, or "All rights reserved"
  "tags": ["minimal", "blue"],           // up to 8
  "version": "1.0.0",
  "id": "918407665",                     // optional fixed 9-digit band ID; normally leave it out
  "targets": ["band-212x520", "band-192x490"], // optional; the devices to build for (default: band-212x520)
  "responsive": true,                    // optional; render main.html at each target's own size (see Targets)
  "styles": [                            // optional, up to 8; each one sets CSS custom properties on :root
    { "name": "Blue",  "vars": { "--accent": "#9adbff" } },
    { "name": "Ember", "vars": { "--accent": "#ff8a4c" } }
  ]
}
```

Every build gets a fresh random band ID unless you pass `--id` or set `"id"`. The band won't replace a face whose ID it already has, so a fresh ID means a new build installs next to the old one. With a fixed ID, delete the old face on the band first.

Styles are colour or layout variants, and they all go into **one** face file. On the band, you long-press the face to pick a style. Each style renders the same HTML with its `vars` applied to `:root`, so write colours as `var(--accent)` and so on.

## Targets

A target is one screen size and the face format its devices read. One source builds a separate face file for each target listed in `face.json` `"targets"`. Without `"targets"`, Facekit builds for `band-212x520`.

| Target | Devices | Screen | Notes |
|---|---|---|---|
| `band-212x520` | Xiaomi Smart Band 10, Smart Band 11 | 212×520 pill (radius 106) | Default. Band 10 editor scale. Lua supported |
| `band11-212x520` | Xiaomi Smart Band 11 | 212×520 pill (radius 106) | Full-size slot thumbnails and outlines. Lua supported |
| `band-192x490` | Xiaomi Smart Band 9 | 192×490 pill (radius 96) | Palette images only |
| `band-336x480` | Xiaomi Smart Band 9 Pro, Smart Band 10 Pro | 336×480 rounded rectangle (radius 48) | Palette images only |
| `watch-432x514` | Redmi Watch 5, Redmi Watch 6 | 432×514 rounded rectangle (radius 108) | Palette images only. Needs `"responsive": true` |

**The 212×520 layout has been tested on the Band 10 and 11.** The other targets follow the layout of those devices' own faces, but nobody has installed a Facekit build on them yet. Treat those builds as experimental, and keep a way to switch back to a stock face. Other models, such as the Smart Band 8 Pro, Redmi Watch 4 and Redmi Watch 6 Active, use a different file format and are not targets.

The files differ per target in more than size. Both 212×520 targets keep a normal and an always-on record for every style and the header values checked on the Band 10. The other targets get the header values and record layout their devices' own faces use: an always-on record only for styles that have one, and every image stored as a 256-colour palette image. Their face-list preview also has the size those devices use.

### Two ways to cover several screens

**Scaled (the default).** Facekit renders the page once at 212×520 and scales every part to fit each target, centred. This suits the Smart Band 9, which is a slightly smaller pill. On a wider screen the scaled layout leaves black bars at the sides, and Facekit warns about it. Watch targets refuse a scaled build.

**Responsive (`"responsive": true`).** Facekit renders the page once per target at that target's own size, so the layout can use the whole screen. The page gets these hooks:

- `<html data-target="band-336x480" data-shape="rounded-rectangle">`, for selectors such as `[data-shape="rounded-rectangle"] .time { … }` or `[data-target="band-192x490"] …`.
- CSS custom properties on `:root`: `--omb-screen-width`, `--omb-screen-height` and `--omb-screen-radius` (in px), and `--omb-screen-shape` (`capsule` or `rounded-rectangle`). For example, `body { width: var(--omb-screen-width); height: var(--omb-screen-height) }` and `font-size: calc(var(--omb-screen-width) * 0.3)`.
- Media queries: the viewport is the target's screen, so `@media (min-width: 300px)` and `@media (min-aspect-ratio: 3/5)` work.
- A part with `display: none` on a target (a live element, row, slot, tap area or animation) is left out of that target's face, so a tap area or number can exist on some targets only.

The starter template (`facekit init`) is responsive and builds for all four screen sizes. Each target's `sheet.png` shows what to check, and Facekit warns when a live part reaches past a target's edge or into its rounded corners, where the device cuts it off.

Facekit doesn't write a face file to the top of `dist/`: each file suits only its own devices, so you always pick one from a target folder.

## Writing the HTML

- The page is a fixed 212×520 canvas (each target's size when the face is responsive; see [Targets](#targets)). Use absolute positions in CSS pixels. The display is a pill shape: Facekit masks the corners (radius 106) on full-screen layers, so keep content away from the rounded ends.
- HTML and CSS only. Scripts, event handlers, iframes, video, audio, canvas and any `http(s):` URL are rejected. The renderer blocks all network access.
- Fonts: load every font with `@font-face`. Facekit comes with Barlow and Barlow Condensed (Medium, SemiBold, Bold) and Urbanist Bold, linked as `url(/@facekit/fonts/Barlow-Bold.woff2)`; see `fonts/` for the file names. Put any other font in `assets/` with a licence that allows redistribution, such as the OFL. A system font renders differently on another machine and in the store builder, so Facekit warns about any unbundled font.
- Everything that isn't inside a `data-omb` element becomes **one background image**. Gradients, shadows, SVG and filters are all fine there.
- CSS animations and transitions are turned off. A face is a set of still images.

### `data-omb`: live elements

Put `data-omb="<source>"` on an element to make its whole subtree live. Inside it, `{…}` text is filled with the value. Facekit renders the element once per value, or once per digit, in its own style, then crops each image to its ink and places it where the element sits.

```html
<span data-omb="minute" style="left:150px;top:120px;font:700 60px Barlow">{v:02}</span>
<span data-omb="steps" style="left:30px;top:400px;font:600 20px Barlow">{v}</span>
<span data-omb="battery" style="left:140px;top:56px;font:700 17px Urbanist">{v}<span data-omb-unit>%</span></span>
<div data-omb="weather" data-omb-values="0,1,2,3">
  <svg data-omb-when="0">…sun…</svg>
  <svg data-omb-when="1|2">…cloud…</svg>
  <svg data-omb-when="else">…rain…</svg>
</div>
<div data-omb="battery" data-omb-values="0..100/10" style="--w:calc(30px * var(--v) / 100)">…a bar whose width uses var(--v)…</div>
```

| Attribute | On | Meaning |
|---|---|---|
| `data-omb="<source>"` | live element | Data source (table below). Live elements can't be nested |
| `data-omb-as="number"` / `"frames"` | live element | **number**: one image per digit 0–9 and `-`, laid out by the band (small, works for any value). **frames**: one whole image per value; for a value without its own frame the band shows the closest lower one (checked on a Band 10), and Facekit drops frames identical to the one before. Default: number when the text is a plain `{v}` or `{v:0N}`, with no `data-omb-when` or `var(--v)` (in a `style` attribute or any CSS rule that reaches the element or its children, including rules nested or inside an `@media` or `@supports` block that applies to the screen), and the source has more than 12 values; otherwise frames |
| `data-omb-as="hand"` | live element | An analog hand or gauge needle: draw it **pointing at 12 o'clock**; the band turns it about its CSS `transform-origin` (default: its centre). See *Analog hands* below |
| `data-omb-angle="a..b"` | hand, arc | Degrees the hand or arc turns through, clockwise from 12 o'clock. Default `0..360` (hour hands: `0..720`, so they go round twice a day) |
| `data-omb-as="arc"` / `"bar"` | live element | Progress drawn by the band: a ring that fills clockwise, or a bar that grows from one edge. Two images, any value. See *Progress* below |
| `data-omb-track` | descendant of an arc or bar | The empty part, drawn under the fill |
| `data-omb-grow="right\|left\|up\|down"` | bar | Which way the bar grows. Default `right` |
| `data-omb-row` | a flex container | A row the band lays out, so items move up against a number as it changes width. See *Rows* below |
| `data-omb-tap="<app>"` | any element | Tapping the element's box opens a band app. See *Tap areas* below |
| `data-omb-anim` | an `<img>` of a GIF or animated WebP | The band plays it as a frame animation. See *Animations* below |
| `data-omb-slot` | a sized box | An editable slot: the wearer picks what it shows in the band's face editor. See *Editable slots* below |
| `data-omb-option="<name>"` | direct child of a slot | One choice for the slot, named in the face editor. The first is the default. Can carry `data-omb-tap` |
| `data-omb-values="…"` | frames | Which values get a frame: `0..59`, `0..100/10` (step 10), or `0,1,2,5`. Default: the source's whole range (weather: its code list). At most 255 frames |
| `data-omb-when="…"` | any descendant | Show this child only for matching values: `3`, `1\|2`, `10..19`, `<=20`, `>80`, `else` (none of its siblings matched) |
| `data-omb-unit` | descendant of a number | A suffix such as `%`, `°C` or `bpm`, drawn after the last digit (left-aligned numbers only) |
| `data-omb-align="left\|right\|center"` | number | Which edge stays fixed as the digit count changes. Default: the element's computed `text-align` (`start` is left) |
| `data-omb-digits="N"` | number | Most digits shown, 1–9. Default: the `:0N` pad width, else the source's maximum |
| `data-omb-smooth="on\|off"` | live element, or `<body>` for the background | Force or forbid 16-bit dithering. Default: automatic, on for images that are mostly smooth gradient |
| `data-omb-name="…"` (or `id`) | live element | Name used in warnings |
| `data-omb-fill="background"` | any element | Fill the element with the background image behind it, to cover static art under a live part |

Inside a live element:

- `{v}` is the value. `{v:02}` pads it to 2 digits. Expressions use `v`, whole numbers, `+ - * / % ( )`, where `/` rounds down and `%` never goes negative. For example, `{(v+59)%60:02}` is the previous minute.
- Filters: `{v|weekday}` gives Tuesday, `{v|wkd}` Tue, `{v|month}` July, `{v|mon}` Jul, `{v|ampm}` AM/PM, and `{v|h12}` turns 0–23 into 12, 1…11. Use CSS `text-transform` for upper case.
- `var(--v)` is set to the value on the live element for each frame, so CSS can draw bars, rings and angles: `width: calc(27px * var(--v) / 100)`, `transform: rotate(calc(var(--v) * 6deg))`. `data-v` is set too, so `[data-v="0"]` selectors work.

**Analog hands.** One image per hand, turned by the band, so they cost almost nothing:

```html
<div data-omb="hour" data-omb-as="hand" style="position:absolute;left:102px;top:60px;width:8px;height:62px;background:#fff;border-radius:3px;transform-origin:4px 52px"></div>
<div data-omb="minute" data-omb-as="hand" style="position:absolute;left:103px;top:28px;width:6px;height:94px;background:#9fd0ff;transform-origin:3px 84px"></div>
<div data-omb="battery" data-omb-as="hand" data-omb-angle="-120..120" style="…a needle…;transform-origin:1px 18px"></div>
```

All three above turn about (106, 112). For hands, `data-omb-values="a..b"` is the value range the angle covers. Defaults: `hour` 0..24, `minute` and `second` 0..60, other sources their full range; values outside it stop at the ends. On the band the hour hand creeps on with the minutes (halfway at :30), and the minute and second hands tick once per minute and second; previews do the same.

Hands work in `aod.html` too, so an analog face keeps its dial on the always-on screen: dim hour and minute hands, shaped like the main ones, over a few dim ticks, with no seconds hand.

**Progress.** Draw the arc or bar full, and mark the empty track with `data-omb-track`. The band draws the track, then the full picture cut at the value, so a ring or bar costs two images whatever its range:

```html
<div data-omb="battery" data-omb-as="arc" data-omb-values="0..100" style="position:absolute;left:46px;top:110px;width:120px;height:120px">
  <div data-omb-track style="position:absolute;inset:0;border-radius:50%;border:10px solid #1d3b33"></div>
  <div style="position:absolute;inset:0;border-radius:50%;border:10px solid #5ef2c0"></div>
</div>
<div data-omb="steps" data-omb-as="bar" data-omb-values="0..10000" style="position:absolute;left:26px;top:256px;width:160px;height:12px">
  <div data-omb-track style="position:absolute;inset:0;border-radius:6px;background:#3a2a12"></div>
  <div style="position:absolute;inset:0;border-radius:6px;background:#ffb454"></div>
</div>
```

An arc turns about the element's `transform-origin` (default: its centre), from the first `data-omb-angle` angle; `data-omb-values` is the value range it covers (default: the source's range). Values outside it stop at the ends. Both work on a Band 10 (checked 2026-12-07).

**Rows.** Static text next to a number sits where the sample value left it, so `82%` becomes `9 %` when the number shrinks. In a `data-omb-row` the band lays the items out instead, like a CSS flex row:

```html
<div data-omb-row style="position:absolute;left:20px;top:278px;width:172px;height:24px;display:flex;align-items:center;justify-content:center;gap:4px">
  <span>STEPS</span><span data-omb="steps" data-omb-as="number">{v}</span><span>/10k</span>
</div>
```

Each direct child is one item: a live number or frame list, or a static element captured as an image of its box. Wrap loose text in a `<span>`. The row must be `display: flex` with the default `flex-direction: row` and no wrapping; `justify-content` can be `flex-start`, `center` or `flex-end`, and `gap` sets the spacing. Items are centred vertically in the row's content box and are cut at its top and bottom. Rows work on a Band 10 (checked 2026-12-07).

**Tap areas.** `data-omb-tap="heartRate"` makes the element's box open that app when tapped. The element still draws normally. Apps: `heartRate`, `stress`, `activities`, `weather`, `alarm`, `stopwatch`, `countdown`, `worldClock`, `calendar`, `music`, `findPhone`, `settings` (all checked on a Band 10, 2026-12-09). Keep tap areas at least 40×40 pixels.

**Editable slots.** A slot is a box whose content the wearer chooses: hold the face on the band, tap Edit, then swipe through the options. Each direct child of the slot is one option. Draw every option to fill the slot (for example with `position:absolute; inset:0`); Facekit shows one at a time while it renders.

```html
<div data-omb-slot style="position:absolute;left:29px;top:112px;width:154px;height:154px">
  <div data-omb-option="Steps" data-omb-tap="activities" style="position:absolute;inset:0">
    …a steps ring and number…
  </div>
  <div data-omb-option="Battery" data-omb-tap="settings" style="position:absolute;inset:0">
    …a battery ring and number…
  </div>
</div>
```

- The first option is the default. The face editor shows the option's name (at most 35 bytes) and a thumbnail Facekit draws from the option itself, plus a blue outline of the slot. The outline follows the slot's `border-radius`, so give a round slot `border-radius:50%`.
- Keep each option's drawing inside the slot's box.
- An option can hold static art and any live element except a row. `data-omb-tap` on the option opens an app when the slot is tapped. Put it on the option, not inside it.
- `sheet.png` and `facekit preview` show every option.
- A face with a slot is always packed in the multi-style layout, since the band only offers its face editor for those.
- Slots work on a Band 10 (checked 2026-12-09).

For a non-rectangular picker outline, set `data-omb-frame-path` on the slot to an SVG path in local pixels, for example `M4 4H166L85 60Z` for a 170×64 triangle. The outline does not change the tap area.

**System history slot (Band 10/11).** On either 212×520 target, reserve an empty region in `main.html`:

```html
<div data-omb-slot="band10-history" style="position:absolute;left:0;top:309px;width:212px;height:76px"></div>
```

The band draws the chart and its outline. Facekit leaves it blank in previews. The slot from Band 10 face 120917353508 (o66cn v3.1.33) showed existing steps and heart rate data on a Xiaomi Smart Band 11 (firmware version unknown).

Facekit assigns distinct resource IDs across styles and always-on screens. Identical screens can share a record. A two-style face installed on the Band 11 with separate slot IDs. Check the outlines on the band after saving and switching styles.

**Animations.** `<img data-omb-anim src="cat.gif">` plays a GIF or animated WebP on the band. Size and place the `<img>` like any other; Facekit fits every frame to its box (`object-fit` fill, contain or cover, centred) and cuts it at the screen edge.

```html
<img data-omb-anim data-omb-repeat="once" src="assets/cat.gif" style="position:absolute;left:0;top:220px;width:212px;height:300px">
```

| Attribute | Meaning |
|---|---|
| `data-omb-repeat="loop\|once\|N"` | Play forever, once, or N times. Default: the file's own loop count (usually forever) |
| `data-omb-fps="12"` | Frames per second (at most 60). Default: the file's frame delay. The band shows every frame for the same time, so frames with different delays get their median |
| `data-omb-every="2"` | Keep every second (third, …) frame and play each one longer. Halves (thirds) the size |

- The animation is drawn in page order among the live parts: above `data-omb` elements before it and below those after it. Everything static, wherever it is in the page, goes in the background underneath.
- Frames are reduced like any other part (64 colours, or 256 for smooth art), cropped to what they draw and compressed. Each frame still costs a picture of its box: 60 full-screen frames come to about 2 MB, so prefer a small box, few frames and `data-omb-every`.
- At most 255 frames. Not on the always-on screen, and not inside a live element, row or slot. Transforms, opacity, filters and rounded corners on it or a wrapper aren't applied to the frames (the build warns).
- Previews show the first frame; `preview.html` plays it (click the face to replay).
- Animations work on a Band 10 (checked 2026-12-10): looping at the set speed, playing once or N times and then stopping, a full-width 24-frame animation, and animations in every colour style.

**Numbers or frames?** Numbers are small and handle any value, but each digit is a separate image, so per-digit spacing comes from the font's widest digit. Frames can be anything (styled whole strings, icons, bars, rings, or a `{v:02}` time that keeps its kerning), and they cost one image per value. Big time digits look best as frames, with `hour` taking 24 frames and `minute` 60. Use numbers for steps, calories and the always-on screen.

### Data sources

Run `facekit sources` for the live list. ✓ means the source has been seen working on a band.

| Source | Values | ✓ | Notes |
|---|---|---|---|
| `hour` | 0–23 | ✓ | Follows the band's 12/24-hour setting: in 12-hour mode it gives 1–12. Pair it with `amPm` |
| `minute` | 0–59 | ✓ | |
| `second` | 0–59 | ✓ | Redraws every second while the screen is on |
| `amPm` | 0 AM, 1 PM | ✓ | |
| `day` | 1–31 | ✓ | |
| `weekday` | 0 Sunday – 6 | ✓ | |
| `month` | 1–12 | ✓ | |
| `year` | 2000–2099 | | |
| `battery` | 0–100 | ✓ | |
| `steps` | 0–99999 | ✓ | |
| `stepPercent` | 0–100 | | |
| `calories` | 0–9999 | ✓ | Active kcal |
| `caloriePercent` | 0–100 | | |
| `heartRate` | 0–220 | ✓ | |
| `heartRateZone` | 1–5 | | |
| `stress` | 0–100 | | |
| `standCount` | 0–24 | | |
| `sleepHours` | 0–24 | ✓ | Whole hours slept last night |
| `temperature` | −40–60 °C | ✓ | Numbers draw a minus sign |
| `weather` | condition codes | ✓ | Use frames with `data-omb-when`; `facekit sources` lists the codes |
| `bluetooth` | 0/1 | | Phone connected |
| `dnd` | 0/1 | | Do Not Disturb on. **Doesn't work on a Band 10:** it stayed 0 with Do Not Disturb on |
| `locked` | 0/1 | | |

Also available. Seen working on a band (2026-12-07): `hour12` (1–12 whatever the setting), `is24h`, `stepGoal`, `standPercent`, `humidity`, `heartRateMin`/`heartRateMax`, `sunsetHour`/`sunsetMinute`, `alarmHour`/`alarmMinute`, `worldHour`/`worldMinute`; `uv` and `charging` (2026-12-10). Not yet checked: `secondTens`/`secondOnes`, `dayTens`/`dayOnes`, `calorieGoal`, `exerciseMinutes`, `exercisePercent`, `spo2` (shows `--` with no reading), `temperatureF`, `aqi`, `tempMax`/`tempMin`, `sunriseHour`/`sunriseMinute`. `facekit sources` lists their ranges.

For `aqi` image lists, use `2147483647` as the last value for a no-data frame. Facekit then writes `0x600` instead of `0x200`, as in Band 11 face 120917426783.

### Lua

A face can carry a Lua 5.4 script that the band runs with its LVGL bindings, for things HTML can't describe: games, physics, drawings that react to taps. Works on a Band 10 (checked 2026-12-09). Add a `lua` block to `face.json` and a `lua/` folder:

```
my-face/
  face.json      … "lua": { "entry": "main.lua", "mode": "face" }
  main.html
  lua/
    main.lua     the script
    img/ball.png any PNG; packed as an LVGL image, img/ball.bin
    best.txt     text files (.txt, .json, .csv) are packed as they are, as starting data the script can read and rewrite
```

- `"mode": "face"`: the script draws as part of the face, above the HTML's static art and below its live elements. Lua doesn't run on the always-on screen.
- `"mode": "app"`: the face is ordinary HTML, and an element with `data-omb-tap="lua"` opens the script full screen, like an app. A swipe right or `navigator.finish { appID = 0x38, pageID = 0 }` closes it.
- Files sit next to the script: load them as `SCRIPT_PATH .. "img/ball.bin"`. Files the script writes there stay when the wearer switches faces. PNGs with more than 256 colours are reduced to 256.
- `facekit build` runs the script in a stand-in for the band's runtime and draws the result into the previews and `sheet.png` (app mode adds a "Lua app" tile). Text uses a different font and objects use LVGL's default look unless the script sets it, so check the real thing on the band. The build fails on syntax errors and on runtime errors (an `error("")` with no message included), both while the script loads and runs its first second and in any of the previews, and warns about unknown calls and timers that keep running with the screen off. A script that runs for more than 20 million steps in all (an endless loop, or many short coroutines: every coroutine counts as at least 100 steps) or 20 seconds is stopped, and the build fails. So does one that asks for more than 256 MB of memory, even if it catches the "not enough memory" error with `pcall` and carries on.
- **What a script may not use:** Facekit reads every `.lua` file in full, including code that may never run, and the build fails on anything Lua itself wouldn't read and on every way to run text as code or reach globals by name: `load`, `loadstring`, `dofile`, `loadfile`, `string.dump`, `_ENV`, `_G`, `rawget`, `rawset`, `rawequal`, `rawlen`, `getmetatable`, `debug` and `package`. So code lives only in `.lua` files, and `.txt`, `.json` and `.csv` files are data. `require` takes a band module's name written out in quotes: `lvgl`, `dataman`, `topic`, `vibrator`, `navigator`, `screen`, `miwear`, `activity` or `animengine` (Lua's own libraries, like `string` and `math`, are already globals). The stand-in runtime leaves all of these out too. This holds for both modes, and it may refuse an unusual script that would do no harm.
- **dataman (band data):** `dataman.subscribe(topic, obj, function(obj, value) … end)` calls back with the value ×256 (divide by 256; some values are fractional). Only face-mode scripts get it: in a Lua app every subscribe fails with "null dataman", so apps have `os.date` and nothing else. Some topics call back as soon as you subscribe, others only once the face is shown again, so subscribe when the script loads and show a placeholder until the first value. The topics below are checked on a Band 10. Others can crash the band, and because the active face loads at every boot, a crash as the face loads makes the band reboot until it is factory reset. So the build refuses any other topic in a face, in every `.lua` file and in code that may never run. It must be able to read each topic from the source, so write every subscription as `dataman.subscribe("timeSecond", …)`, with the topic in quotes, and set dataman once with `local dataman = require("dataman")` (or write `require("dataman").subscribe("timeSecond", …)`). Every other use of the name `dataman`, of a local set from it, or of `topic`, fails the build: a topic in a variable, built from pieces or with escapes, `dataman:subscribe`, passing dataman around, indexing it, setting it again, or reusing its name for something else (a function parameter, say), as do the word `subscribe` and the text `"dataman"` anywhere else. The stand-in run checks again whatever code runs: subscribing to an unconfirmed topic there is an error, however the script got to the call. To try a new name, subscribe to it only after a tap, so a crash reboots the band once, and build with `--allow-unconfirmed-topics`. It lets through unconfirmed topics written out in quotes, and nothing else.

  | Topics | Value |
  |---|---|
  | `timeHour`, `timeMinute` | hour and minute with a fraction (5.77 at 5:46; 46.7 at 46:42), for smooth hands |
  | `timeSecond`, `timeHourHigh`/`Low`, `timeMinuteHigh`/`Low`, `timeSecondLow` | the second, and single digits |
  | `dateYear`, `dateMonth`, `dateDay`, `dateWeek` | 2026, 1–12, 1–31, weekday (Thursday = 4) |
  | `systemStatusBattery`, `systemStatusCharge`, `systemStatusBluetooth`, `systemStatusDisturb` | battery %, and 0/1 for charging, connected, do not disturb (seen as 0; not yet seen changing) |
  | `healthStepCount`, `healthStepTarget`, `healthStepProgress` | steps, goal, % of goal |
  | `healthCalorieValue`, `healthCalorieTarget` | kcal, goal |
  | `healthHeartRate`, `healthOxygenSpO2`, `healthPressureIndex` | bpm, SpO₂ %, stress; 0x7fffffff (8388608 after ÷256) when there's no reading |
  | `healthStandCount`, `healthStandTarget`, `healthExerciseDuration`, `healthSleepDuration` | stand hours, goal, exercise minutes, hours slept (fractional) |
  | `weatherCurrentTemperature`, `weatherTodayTemperatureMax`/`Min`, `weatherTemperatureUnit` | temperatures; unit 0 = °C |
  | `weatherCurrentHumidity`, `weatherCurrentUVIndex`, `weatherCurrentAirQualityIndex`, `weatherCurrentSunRiseHour`, `weatherCurrentSunSetHour` | %, UV index, AQI, hours |

  `batteryLevel` and `weatherCondition` are rejected (use `systemStatusBattery`), `healthCalorie` and `healthSleepScore` send nothing, and the `…String…` topics send a number, not text.
- The store doesn't take Lua faces yet.
- Lua builds for `band-212x520` and `band11-212x520`. Any other target listed in `"targets"` fails with an error, and the Band 10 build still goes ahead.

What the band has been seen to run:

```lua
local lvgl = require("lvgl")
local root = lvgl.Object(nil, { x = 0, y = 0, w = 212, h = 520, bg_opa = 0, border_width = 0, pad_all = 0 })
root:clear_flag(lvgl.FLAG.SCROLLABLE)
local font = lvgl.Font("MiSans-Regular", 22)
local clock = lvgl.Label(root, { x = 12, y = 60, text = "", text_color = "#ffffff", text_font = font })
local ball = lvgl.Image(root, { x = 90, y = 200, src = SCRIPT_PATH .. "img/ball.bin" })
local box = lvgl.Object(root, { x = 56, y = 404, w = 100, h = 38, radius = 19, bg_color = "#2d6cdf", bg_opa = 255, border_width = 0 })
box:add_flag(lvgl.FLAG.CLICKABLE)
local vibrator = require("vibrator")
box:onClicked(function() vibrator.start { type = vibrator.type.KEY_BOARD } end)
root:onevent(lvgl.EVENT.PRESSED, function() local x, y = lvgl.indev.get_act():get_point() end)
require("dataman").subscribe("timeSecond", clock, function(obj, value) obj:set { text = os.date("%H:%M:%S") } end)
local timer = lvgl.Timer { period = 33, cb = function(t) ball:set { x = 90 } end }
function ScreenStateChangedCB(pre, now, reason)   -- now is "ON" or "OFF"
  if now == "ON" then timer:resume() else timer:pause() end
end
local f = io.open(SCRIPT_PATH .. "best.txt", "r")  -- and "w" / "a" to write
```

Set `bg_opa`, `border_width` and `pad_all` on every object: LVGL's defaults draw a white box. `os.date` gives 24-hour time whatever the band's setting.

## Band limits

| | |
|---|---|
| Screen | 212×520, pill-shaped (corner radius 106). Other targets: see [Targets](#targets) |
| Face file | 6 MB at most. Above about 4.5 MB is untested |
| Styles | 8 at most, all in one file |
| Frames per live element or animation | 255 at most |
| Colours | Facekit reduces parts to 64 colours and full-screen layers to 256 dithered colours. Smooth gradients are dithered for the 16-bit display first |
| Always-on | Keep it mostly black (under 30% lit) and in the main face's style. Numbers rather than frames keep it small; analog faces use hour and minute hands |

Ways to shrink a big face: use fewer styles, use numbers instead of frames, use fewer frame values (`0..100/10`), use flatter colours (`data-omb-smooth="off"`), and keep live elements small. A time drawn as frames costs 24 + 60 images per style.

## Commands

| Command | What |
|---|---|
| `facekit init <dir> [--name]` | New project from the starter template |
| `facekit build <dir> [--id <9 digits>] [--target <id>] [--out <dir>] [--json]` | Build every target in `face.json`, or only `--target`. Writes `<target>/face.face`, `preview-<n>.png`, `preview-aod.png`, `sheet.png` and `frames.png` per target, and one `report.json`. Each build first deletes these files from the target folders, so the output folder (default `dist/`) must not be a link out of the project, nor a target folder a link out of the output folder; the build refuses them. An output folder picked with `--out` may be anywhere. A target that fails doesn't stop the others. Exits 0 when at least one target built; otherwise `report.json` lists `errors`. To keep files small, the preview embedded for the band's face list is 106×260 and data identical across styles is stored once; `--no-small-preview` and `--no-share-across-styles` turn these off |
| `facekit check <dir>` | Build into a temporary folder and print warnings and errors |
| `facekit preview <dir \| file.face> [--target <id>] [--out]` | Write a self-contained `preview.html`: target and style chips, normal/always-on, time, 12/24 h, sliders for every source. For a `.face` file, `--target` says which screen it's for (Facekit guesses from its background otherwise) |
| `facekit unpack <file.face> <dir>` | Write every image of a built face, plus `elements.json` |
| `facekit sources` | List data sources and weather codes |
| `facekit install-browser [--with-deps]` | Download the Chromium build the renderer expects (not needed with `FACEKIT_CHROMIUM`) |
| `facekit publish <dir> [--no-wait]` | Upload the source to the community store (see below) |
| `facekit status <versionId>` / `facekit appeal <versionId> --message …` | Follow a submission / ask for human review of a rejection |
| `facekit account` | Your publisher name and faces, with a claim link while you're anonymous |
| `facekit login --token <token>` | Save a publisher token (or set `OMB_PUBLISHER_TOKEN`) |

### `facekit build` output

```
dist/
  report.json
  band-212x520/   face.face  preview-0.png …  preview-aod.png  sheet.png  frames.png
  band-192x490/   …          (one folder per target that built)
```

| File | What |
|---|---|
| `<target>/face.face` | The installable face for that target's devices, with every style in one file. Not written when the target has errors |
| `<target>/preview-<n>.png` | Style *n* as the device draws it, decoded from that `face.face` |
| `<target>/preview-aod.png` | The always-on screen of the first style |
| `<target>/sheet.png` | Contact sheet: every style, always-on screens, 12 h/24 h and wide-value cases |
| `<target>/frames.png` | Every image in the file on a grid |
| `report.json` | `{formatVersion: 2, id, name, version, styles, hasAod, size, sha256, files, warnings, errors, targets}` |

In `report.json`, `targets` has one entry per target built: `{id, ok, errors, warnings, size, sha256}`. `files` lists paths relative to `dist/`, such as `band-212x520/face.face`. The top-level `size` and `sha256` are those of the first target that built. The top-level `warnings` and `errors` hold the project's own messages once, plus each target's, prefixed with the target ID when there are several targets.

## Publishing

`facekit publish <dir>` zips `face.json`, the HTML files and `assets/` and uploads them to the store at `https://store.omb.touchtech.club`. Set `FACEKIT_STORE_URL` to use a different store. The store rebuilds the face from source in a sandbox, checks it, and lists it on the store website, which the OpenMemeBand app opens to install faces on the band. A face that passes the checks goes live; anything borderline waits for a person.

- **No sign-up.** Without a token, the first publish is anonymous: the store returns a secret publisher token once, Facekit prints it with a claim link and saves it to `~/.config/openmemeband/facekit/credentials.json` (mode 0600). The token is what lets you publish updates, so keep it safe.
- **Accounts (optional).** Sign in on the store website with GitHub or Google and open the claim link (`/claim#token=…`) to move your anonymous faces into your account. The token keeps working. Tokens made on the website work too: set `OMB_PUBLISHER_TOKEN` or run `facekit login --token …`.
- **Updates.** After the first publish, `face.json` gets `"store": {"slug": …}`. Publishing again sends a new version of the same face, and the app offers it as an update.
- **Rules.** Brands and well-known characters are fine as fan work; don't copy other people's art, and use only fonts you may redistribute. Nothing sexual, hateful or illegal. Suggestive or edgy faces are allowed but marked sketchy, which hides them unless a viewer turns them on. Every frame is checked, not just the previews.

## Library

```ts
import { buildProject, decodeFaceFile, previewHtml } from '@openmemeband/facekit'
const result = await buildProject('my-face', { id: '712345678' })
```

## Format notes

The face file layout (headers, multi-style records, widget definitions, the image codec) is described in [`docs/protocol/spec-face-rpk-formats.md`](../docs/protocol/spec-face-rpk-formats.md). Facekit writes multi-style faces as one file with a normal and an always-on record per style, and sets the main-header field the band uses to show its style picker. For the other targets it writes the record layout and header values those devices' own faces use (see [Targets](#targets)).

## Licence

MIT (see [LICENSE](LICENSE)). Third-party notices are in [LICENSE-THIRD-PARTY](LICENSE-THIRD-PARTY). The examples and the starter template include their own font licences and icon credits.
