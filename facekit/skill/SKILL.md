---
name: facekit
description: Design, build and optionally publish a Xiaomi Smart Band 10 watch face with Facekit (HTML/CSS → .face), optionally also for the Smart Band 9, Band 9 Pro / 10 Pro and Redmi Watch 5 / 6. Use when someone asks for a Band 10 / OpenMemeBand watch face, wants to change one, or wants to publish one to the OpenMemeBand community store.
---

# Making a Band 10 watch face with Facekit

You write the face as one static HTML page, 212×520 pixels. Live parts carry `data-omb` attributes. `facekit build` turns the page into a `.face` file and renders previews **from the built file**, so the previews show exactly what will install. Your job is to turn the user's idea into a face they approve, hand them the file, and then ask whether they want to publish it.

Run Facekit with `npx @openmemeband/facekit <command>`. `bunx @openmemeband/facekit <command>` works too. From an OpenMemeBand checkout, run `bun install` in `facekit/` once, then use `bun facekit/src/cli.ts <command>`. Facekit needs Node 22.18 or later (or Bun) and Chromium. If a build says Chromium is missing, run `facekit install-browser`, or set `FACEKIT_CHROMIUM` to a Chrome or Chromium binary.

## The flow

1. **Brief.** Ask only what you need, in one short message: the idea, mood or theme; the colours; what the face should show (time is a given; maybe date, battery, steps, heart rate, weather, sleep); any inspirations or reference images; any pictures, drawings or fonts they want in it; whether it needs an always-on screen; and how many colour styles (1–8). If the user already gave enough, skip this and say what you assumed.
2. **Assets.** Use what the user gives you, or make your own: SVG and CSS gradients drawn in the page, generated images, and fonts with a redistributable licence such as the OFL. Put every file in `assets/` and link it by relative path. Note each asset's source and licence in `assets/CREDITS.txt`. Never pull in brand logos, characters, other people's art, or fonts you can't redistribute. If the user asks for one, explain that they can keep it for themselves but can't publish it.
3. **Build.** Run `facekit init my-face`, edit `face.json`, `main.html` and `aod.html`, then run `facekit build my-face`. Read every warning in the output, fix what it points at, and build again.
4. **Show `dist/band-212x520/sheet.png`** (each target has its own folder in `dist/`; show every target's sheet). Show the user the contact sheet image itself, not a description of it. It has every style, the always-on screens, 12 h and 24 h times, and low and wide values. Point out anything you're unsure about. For an interactive check, `facekit preview my-face` writes `dist/preview.html`, with sliders for every value.
5. **Iterate** until the user says it's right. Each round: change, build, show the sheet. Don't hand over a face the user hasn't approved.
6. **Hand over `dist/band-212x520/face.face`**, or the target folder for the user's device (see Targets below). To install it, the user copies the file to the phone and opens OpenMemeBand → **Band → Faces & apps → Install face from file**. Every build gets a new ID, so a rebuilt face installs next to the old one instead of replacing it. Tell the user to delete the old one on the band.
7. **Ask whether they want to publish it** to the OpenMemeBand community store, so other people can find it in the app (not for Lua faces yet). Publish only if they say yes. Before publishing:
   - **Check the rules.** Brands and well-known characters are fine as fan work the user made. Don't copy other people's artwork, and use only fonts with a redistributable licence. Nothing sexual, hateful or illegal. Suggestive, crude or edgy faces are allowed but are marked **sketchy** and hidden unless a viewer turns them on; if the face is like that, say so. Every frame is checked, not just the previews. Set `license` in `face.json` (for example `CC-BY-4.0`) and `author`.
   - **Explain the token.** Without a token, `facekit publish` publishes **anonymously**: the store makes an anonymous publisher and returns a **secret token once**. Facekit saves it to `~/.config/openmemeband/facekit/credentials.json`. It is the only way to update the face, and anyone holding it can publish as the user. If the user already has a token (made on the store website), they set `OMB_PUBLISHER_TOKEN` or run `facekit login --token …` first, and the face goes straight to their account.
   - **Publish.** Run `facekit publish my-face`. The store rebuilds the face from source, checks it, and replies `live`, `review` (a person will look at it) or `rejected` (with the reason). If the user thinks a rejection is wrong, `facekit appeal <versionId> --message "…"` sends it to a person. To publish an update later, bump `version` in `face.json` and run `facekit publish` again.
   - **Hand over the token.** After an anonymous publish you **must** give the user the token from facekit's output in its own fenced code block, so they can copy it, followed by the claim link it printed (`https://store.omb.touchtech.club/claim#token=…`). Tell them: keep the token private; to own the face in an account, open the link, sign in with GitHub or Google, and claim it. Claiming moves every face made with that token into their account, and the token keeps working for updates.

## Project files

```
my-face/
  face.json   {"formatVersion":1,"name","description","author","license","tags","version","targets"?,"responsive"?,"styles":[{"name","vars"}]}
  main.html   the normal face
  aod.html    optional always-on face
  assets/     fonts, images, CREDITS.txt
  lua/        optional Lua script and its files (see Lua below)
```

Each style in `face.json` is a set of CSS custom properties applied to `:root`, as in `{"name":"Ember","vars":{"--accent":"#ff8a4c"}}`. Write colours in the HTML as `var(--accent)`. All styles go into one face file, and the user long-presses the face on the band to switch between them. Leave `id` out of `face.json` unless you have a reason to fix it.

## Targets: other bands and watches

By default a face is built for the Band 10 only. If the user's message names their device or a Facekit target, build for that target; otherwise ask which device they have. For any device other than the Band 10, add its target to `"targets"` in `face.json`:

| Target | Devices | Screen |
|---|---|---|
| `band-212x520` (default) | Smart Band 10, Smart Band 11 | 212×520 pill |
| `band11-212x520` | Smart Band 11 with full-size editor outlines | 212×520 pill |
| `band-192x490` | Smart Band 9 | 192×490 pill |
| `band-336x480` | Smart Band 9 Pro, Smart Band 10 Pro | 336×480 rounded rectangle (radius 48) |
| `watch-432x514` | Redmi Watch 5, Redmi Watch 6 | 432×514 rounded rectangle (radius 108) |

- **The 212×520 layout has been tested on the Band 10 and 11.** Tell the user plainly that a build for any other target is untested and might not install or might look wrong, and that they should keep a stock face to switch back to.
- Each target gets its own folder: `dist/<target>/face.face`, previews, `sheet.png`, `frames.png`. `dist/report.json` lists every target with `ok`, `errors` and `warnings`. Hand over only the file for the user's device; a file from another folder doesn't suit it.
- **Scaled (default):** the 212×520 page is scaled to fit each target. Fine for the Band 9. Wide screens get black bars (the build warns); watches refuse it.
- **Responsive:** set `"responsive": true` and Facekit renders the page at each target's size. Size the body with `width: var(--omb-screen-width); height: var(--omb-screen-height)`, and place things in proportion: `calc(var(--omb-screen-height) * 0.2)`, or `--x: calc(var(--omb-screen-width) / 212)` and then `calc(96 * var(--x))`. Switch layouts with `[data-shape="rounded-rectangle"] …` (or `[data-target="band-336x480"]`, or a media query such as `@media (min-aspect-ratio: 3/5)`). Wide screens look best with the time side by side and stats in columns. `--omb-screen-radius` and `--omb-screen-shape` are there too. `facekit init` gives a responsive starter that builds for all four screen sizes.
- Lua builds for `band-212x520` and `band11-212x520`. `facekit build --target <id>` builds one target; `facekit preview` has a target switcher.

## Writing the page

- Make it a fixed 212×520 canvas with `body { width:212px; height:520px; position:relative; overflow:hidden; background:#000 }`, and position everything absolutely in px. (Responsive faces size the body from `--omb-screen-width` and `--omb-screen-height` instead; see Targets.)
- The Band 10 screen is a **pill** (corner radius 106), so the top and bottom 106 px are rounded off. Keep text away from the rounded ends and the outer edges, and leave about 10 px inside the pill.
- Use **static HTML and CSS only**: no `<script>`, no `on…=` handlers, no remote URLs, no video or canvas. The renderer has no network. Anything that has to move freely or react to touch goes in a Lua script instead (see Lua below).
- **Bundle every font** with `@font-face`. Facekit comes with Barlow, Barlow Condensed (Medium, SemiBold, Bold) and Urbanist Bold: link them as `url(/@facekit/fonts/Barlow-Bold.woff2)` without copying them. Put any other font in `assets/fonts/` and link it by relative path. Unbundled fonts trigger a warning, and they render differently in the store build.
- Everything outside `data-omb` elements is flattened into **one background image**. Gradients, SVG, shadows, blur and blend modes all work there.
- Live elements are rendered once per value (frames) or once per digit (numbers). Each one is cropped to its ink and placed where the element sits when it shows the sample values (10:08, Tue 14 July, battery 82, 7645 steps, 68 bpm, 24 °C, 7 h sleep).

### `data-omb` reference

| Attribute | Meaning |
|---|---|
| `data-omb="<source>"` | Makes the element and its subtree live. Text inside it can use `{…}` templates. Live elements can't be nested |
| `data-omb-as="number"` | One image per digit, laid out by the band. Small, works for any value. Needs exactly one `{v}` or `{v:0N}` and no `data-omb-when` |
| `data-omb-as="frames"` | One whole image per value. For a value without its own frame the band shows the closest lower one (checked on a Band 10), so list only the values where the picture changes: `data-omb-values="0,1,11,21,31,41,51"`. Facekit also drops frames identical to the one before. Use it for styled times, words, icons, bars and rings |
| `data-omb-values="0..100/10"` | Which values get frames: `a..b`, `a..b/step`, or `a,b,c`. Default: the whole range. At most 255 |
| `data-omb-when="…"` on a child | Show the child only for matching values: `3`, `1\|2`, `10..19`, `<=20`, `>80`, `else` |
| `<span data-omb-unit>%</span>` | A suffix drawn after a left-aligned number |
| `data-omb-align="left\|right\|center"` | The edge a number stays anchored to. Default: the computed `text-align` |
| `data-omb-digits="N"` | The most digits a number shows |
| `data-omb-smooth="on\|off"` | Force or forbid 16-bit dithering for gradients. `<body data-omb-smooth>` sets it for the background |
| `data-omb-fill="background"` | Fill an element with the background behind it |
| `data-omb-as="hand"` | An analog hand or gauge needle, drawn pointing at 12 o'clock and turned by the band about its CSS `transform-origin`. `data-omb-angle="-120..120"` sets the sweep (default 0..360; `hour` 0..720), `data-omb-values="0..100"` the value range |
| `data-omb-as="arc"` / `"bar"` | Progress the band draws: a ring filling clockwise from `data-omb-angle` (default 0..360) about the `transform-origin`, or a bar growing toward `data-omb-grow="right\|left\|up\|down"`. Draw it full; mark the empty part `data-omb-track`. `data-omb-values="0..10000"` sets the range. Two images for any range, so prefer it to frame-drawn bars and rings |
| `data-omb-row` | On a `display:flex` row: the band lays out its direct children (live numbers or frames, and static spans), so `82%` stays together when the value becomes `9`. `justify-content` start, center or end; `gap` for spacing. Wrap loose text in a `<span>` |
| `data-omb-slot` + `data-omb-option="<name>"` | An editable slot the wearer fills from the band's face editor (hold the face, Edit). Each direct child is an option, drawn to fill the slot; the first is the default. Options can hold static art and live elements (no rows) and carry `data-omb-tap`. Use it when the user wants to choose what a spot shows. Give a round slot `border-radius:50%` so the edit frame is round, and keep options inside the box. Works on a Band 10 (checked 2026-12-09) |
| `data-omb-tap="<app>"` | Tapping the element's box opens a band app: `heartRate`, `stress`, `activities`, `weather`, `alarm`, `stopwatch`, `countdown`, `worldClock`, `calendar`, `music`, `findPhone`, `settings`. At least 40×40 px |
| `<img data-omb-anim src="x.gif">` | A GIF or animated WebP the band plays in place, fitted to the img's box. `data-omb-repeat="loop\|once\|N"` (default: the file's loop), `data-omb-fps` (default: the file's delay), `data-omb-every="2"` (keep every 2nd frame, half the size). Drawn in page order among the live parts, above the static art. Not in aod.html, rows, slots or live elements. Works on a Band 10 (checked 2026-12-10) |

Templates: `{v}`, `{v:02}`, `{(v+1)%60:02}`, `{v|wkd}` (Tue), `{v|weekday}` (Tuesday), `{v|mon}` (Jul), `{v|month}` (July), `{v|ampm}`, `{v|h12}`. Inside a live element, CSS gets `var(--v)` and `[data-v="…"]` for each value, so bars and rings can be drawn with `calc(… * var(--v))`.

Without `data-omb-as`, Facekit picks number when the text is a plain `{v}`/`{v:0N}` with no `when` or `var(--v)` and the source has more than 12 values (minutes, steps, calories, heart rate, battery). Otherwise it picks frames. A `var(--v)` counts wherever the element's CSS uses it: inline, in a nested rule, or in an `@media`/`@supports` block that applies to the target's screen.

Sources: `hour`, `minute`, `second`, `amPm`, `day`, `weekday` (0 = Sunday), `month`, `year`, `battery`, `steps`, `stepPercent`, `calories`, `caloriePercent`, `heartRate`, `heartRateZone`, `stress`, `standCount`, `sleepHours` (whole hours slept), `temperature` (°C, can be negative), `weather` (condition codes, listed by `facekit sources`), `bluetooth`, `dnd` (Do Not Disturb; stays 0 on a Band 10, so don't use it), `locked`, and newer ones such as `spo2`, `uv`, `humidity`, `sunsetHour` (see `facekit sources`). A warning means the source hasn't been checked on a band yet. It may still work, but tell the user.

### Recipes

```html
<!-- Big time as whole-string frames: keeps the font's kerning. 24 + 60 images per style. -->
<span data-omb="hour" style="position:absolute;left:20px;top:80px;font:700 96px/1 Display;color:var(--ink)">{v:02}</span>
<span data-omb="minute" style="position:absolute;left:20px;top:180px;font:700 96px/1 Display;color:var(--accent)">{v:02}</span>

<!-- Analog hands: one small image each, turned by the band. Pivot = transform-origin; here (106, 112). Draw the dial ticks in the background. -->
<div data-omb="hour" data-omb-as="hand" style="position:absolute;left:102px;top:60px;width:8px;height:62px;background:#fff;border-radius:3px;transform-origin:4px 52px"></div>
<div data-omb="minute" data-omb-as="hand" style="position:absolute;left:103px;top:28px;width:6px;height:94px;background:var(--accent);border-radius:3px;transform-origin:3px 84px"></div>

<!-- Steps as digit images, left-anchored. -->
<span data-omb="steps" style="position:absolute;left:40px;top:430px;font:600 22px/1 Body;color:#fff">{v}</span>

<!-- Battery percent with a unit. -->
<span data-omb="battery" style="position:absolute;left:120px;top:40px;font:600 16px/1 Body;color:#fff">{v}<span data-omb-unit>%</span></span>

<!-- Weekday as words. -->
<span data-omb="weekday" style="position:absolute;left:24px;top:290px;font:600 20px/1 Body;text-transform:uppercase">{v|wkd}</span>

<!-- Battery ring the band fills, with the percent kept together in a row. -->
<div data-omb="battery" data-omb-as="arc" data-omb-values="0..100" data-omb-tap="settings" style="position:absolute;left:46px;top:110px;width:120px;height:120px">
  <div data-omb-track style="position:absolute;inset:0;border-radius:50%;border:10px solid #1d3b33"></div>
  <div style="position:absolute;inset:0;border-radius:50%;border:10px solid var(--accent)"></div>
</div>
<div data-omb-row style="position:absolute;left:46px;top:152px;width:120px;height:36px;display:flex;align-items:center;justify-content:center;font:700 32px/1 Display">
  <span data-omb="battery" data-omb-as="number">{v}</span><span>%</span>
</div>

<!-- Steps bar the band grows, 0 to 10,000. -->
<div data-omb="steps" data-omb-as="bar" data-omb-values="0..10000" style="position:absolute;left:26px;top:256px;width:160px;height:12px">
  <div data-omb-track style="position:absolute;inset:0;border-radius:6px;background:#3a2a12"></div>
  <div style="position:absolute;inset:0;border-radius:6px;background:var(--accent)"></div>
</div>

<!-- Battery bar, 11 frames. -->
<div data-omb="battery" data-omb-values="0..100/10" style="position:absolute;left:80px;top:20px;width:50px;height:8px">
  <div data-omb-when=">20" style="height:100%;width:calc(var(--v) * 1%);background:var(--accent);border-radius:4px"></div>
  <div data-omb-when="<=20" style="height:100%;width:calc(var(--v) * 1%);background:#ff5a4c;border-radius:4px"></div>
</div>

<!-- Weather icons. -->
<div data-omb="weather" data-omb-values="0,1,2,3,7,8,13,18" style="position:absolute;left:150px;top:320px;width:20px;height:20px">
  <svg data-omb-when="0">…sun…</svg>
  <svg data-omb-when="1|2">…cloud…</svg>
  <svg data-omb-when="13">…snow…</svg>
  <svg data-omb-when="else">…rain…</svg>
</div>

<!-- 12-hour designs: hour already follows the band's 12/24 h setting; add AM/PM. -->
<span data-omb="amPm" style="…">{v|ampm}</span>
```

## Lua: games and faces that react

Reach for Lua only when HTML can't do it: a game, physics, a drawing that follows taps or animates freely. Everything else stays HTML, which is smaller and previews exactly.

- Add `"lua": { "entry": "main.lua", "mode": "face" }` (or `"mode": "app"`) to `face.json`, and a `lua/` folder with the script, PNGs (packed as `img/x.bin`: load `SCRIPT_PATH .. "img/x.bin"`) and any starting data as `.txt`/`.json`.
- **face**: the script draws on the face, above the HTML's static art and below its live elements. Make its root transparent (`bg_opa = 0`). **app**: put `data-omb-tap="lua"` on a button in the HTML (a big PLAY pill, at least 120×60); tapping it opens the script full screen. Give the app a BACK button that calls `navigator.finish { appID = 0x38, pageID = 0 }` (a swipe right also closes it).
- Use the calls in the README's Lua example: `lvgl.Object`, `lvgl.Label` (font `lvgl.Font("MiSans-Regular", size)`), `lvgl.Image`, `lvgl.Timer`, `obj:set{}`, `add_flag`/`clear_flag` (`HIDDEN`, `CLICKABLE`), `onClicked`, `onevent(lvgl.EVENT.PRESSED, …)` with `lvgl.indev.get_act():get_point()`, `dataman.subscribe("timeSecond", obj, cb)`, `os.date`, `io.open(SCRIPT_PATH .. "name.txt")`, `require("vibrator").start{…}`. Showing and hiding prepared objects is cheaper than creating and deleting them.
- **dataman:** works only in face mode (a Lua app gets "null dataman"). Subscribe only to the topics in the README's dataman table, each written out in quotes as `dataman.subscribe("timeSecond", …)`, with `local dataman = require("dataman")` set once at the top and never passed around, indexed, reassigned or reused as a name (the build refuses other topics in a face, and any use of dataman it can't read from the source); values arrive ×256, and some only once the face is shown again, so draw a placeholder until the first callback. Unconfirmed names can crash the band, and as the face loads that means rebooting at every boot until a factory reset. Never pass `--allow-unconfirmed-topics` yourself. If the user wants to test a name, subscribe to it only after a tap, a few names at a time, and warn the user first.
- Set `bg_opa`, `border_width` and `pad_all` on every object; LVGL's defaults draw a white box.
- **Battery:** timers at most 30 a second (`period = 33`), and define `ScreenStateChangedCB(pre, now, reason)` to pause them when `now ~= "ON"` and resume on `"ON"`. The build warns when timers have no such callback.
- The build refuses `load`, `loadstring`, `dofile`, `loadfile`, `string.dump`, `_ENV`, `_G`, `rawget`/`rawset`/`rawequal`/`rawlen`, `getmetatable`, `debug`, `package`, and `require` of anything but a band module written out in quotes (`require("lvgl")`), so keep all code in `.lua` files and use `.txt`/`.json` only for data. Never use `os.execute`, `os.remove` or paths outside `SCRIPT_PATH`; the build warns, and the store refuses them.
- The build runs the script in a stand-in runtime and draws the result into the sheet (app mode adds a "Lua app" tile). A runtime error there, in the first second or in any preview, fails the build, and so does a script that runs over 20 million steps in all (every coroutine counted, each as at least 100) or 20 seconds, or that hits the 256 MB memory cap (even if `pcall` catches it). An `error("")` with no message counts as an error too. Fonts and LVGL's exact look differ on the band, so say that the sheet is close but not exact. Fix every `lua:` warning.
- The store doesn't take Lua faces yet: hand over the file, and tell the user it can't be published for now.

## Band limits and tips

- **Size: aim for under 1.5 MB, and treat 2 MB as the ceiling.** The band's face storage is small and users keep several faces. The build warns above 2 MB and refuses above 6 MB. Check the size in the report every build, and tell the user if you trade detail for size.
- **8 styles** at most. Each style repeats every image, so styles multiply the size.
- **255 frames** at most per live element or animation.
- **Animations cost one picture of their box per frame**, even compressed: 60 full-screen frames are about 2 MB. Keep the box tight around what moves, use few frames (8–12 fps is plenty), and reach for `data-omb-every="2"` before cutting detail elsewhere.
- **Colours:** parts are reduced to 64 colours and full-screen layers to 256 (dithered). Smooth gradients are dithered for the 16-bit display automatically.
- **Always-on:** make it look like the main face, dimmed and stripped down: the same fonts and layout, mostly black (under 30% lit), dim colours only. Digital faces use numbers rather than frames. Analog faces keep their dial: put dim hour and minute hands (`data-omb-as="hand"`, no seconds hand) over a few dim ticks in `aod.html`, shaped like the main hands. Hands cost one image each.
- `hour` follows the band's 12/24 h setting. In 12 h mode it gives 1–12, so don't build a 24 h-only design that breaks at 7 PM. The sheet shows both modes.
- Check the low and wide cases in the sheet: battery 9%, 0 steps, −12 °C, 12/31, 18432 steps, 1234 kcal. Make sure nothing overlaps or gets cut.
- To shrink a face, in order of impact:
  1. Times and counters as numbers (a 10-image digit set), never as 24 or 60 whole frames. Plain `{v}` / `{v:02}` text becomes a number automatically.
  2. Fewer styles: each style stores every image it changes (identical images are shared across styles automatically).
  3. Fewer frame values (`0..100/10` instead of `0..100`) and small frame boxes: a frame list costs its box size times its value count.
  4. `data-omb-smooth="off"` on flat art (dithering costs bytes).
  5. Reuse: two numbers in the same font, size and colour share one digit set automatically.
- Put fades, opacity and filters on the `data-omb` element itself, not on a wrapper: live parts are captured on their own, so a wrapper's effects don't reach them (the build warns).
- Big styled two-digit values that can't be a number (the next minute, `{(v+1)%60}`) can still be split: a tens list keyed by `minute` with frames only where the digit changes, plus a ones list keyed by `minuteOnes` (10 frames). See the previous/next minute in `examples/glacier-classic/main.html`. Sources `hourTens`, `hourOnes`, `minuteTens`, `minuteOnes` exist for this.
- Each digit of a number is one image in a slot as wide as the widest digit. Proportional fonts look best with `font-variant-numeric: tabular-nums`.

## Never

- Never install anything on the user's band yourself. Hand over the file.
- Never publish without an explicit yes, or with assets the user doesn't have the rights to.
- Show the publisher token only to the user, in the hand-over above. Never commit it, write it into the project, or log it anywhere else.
