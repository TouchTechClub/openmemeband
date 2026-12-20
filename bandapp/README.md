# Band apps

Quick apps (`.rpk`) for the Xiaomi Smart Band 10 and other capsule-screen bands (see [Screen sizes](#screen-sizes)), written for Xiaomi's Vela JS framework and built with Xiaomi's open `aiot-toolkit` (ISC).

| Folder | App | What it's for |
|---|---|---|
| `nav/` | Navigate (`club.touchtech.openmemeband.nav`) | Google Maps turn-by-turn directions. The phone opens it when directions start; it keeps the screen on and plays distinct vibration patterns for left/right/U-turn/arrival (via `2/59` or `@system.vibrator` fallback) |
| `qr/` | QR codes (`club.touchtech.openmemeband.qr`) | QR codes and barcodes synced from the phone and kept on the band, so they work with the phone away. While one shows, the screen stays on at full brightness |

## Building

CI builds every app on each run. Nightly, dev and stable builds sign them with our release key (secrets `RPK_SIGN_PRIVATE_PEM` and `RPK_SIGN_CERT_PEM` in the `signing` environment) and attach the `.rpk` files to the release next to the APK; other runs, such as pull requests, use the toolkit's debug key and publish nothing. Keep using the same key: the band may refuse to update an app whose certificate changed.

CI builds the band apps before the APK and copies Navigate's and QR codes' `.rpk` into the APK's assets (`bandapps/omb-nav.rpk` and `bandapps/omb-qr.rpk`, from the generated folder `app/build/generated/bandapps`, never committed). The app then suggests them under Faces & apps and installs or updates them from there (QR codes also from its own screen). A local build has no bundled copy, so it doesn't offer that.

To check a change compiles: `npm ci --ignore-scripts && npx aiot build` inside the app's folder.

## Screen sizes

Both apps are laid out in px for the Band 10's 212 × 520 screen (`config.designWidth: 212`). The framework scales every px length by the screen's width / `designWidth` (Vela docs, multi-screen adaptation: a 168 px element is 96 px wide on a 192 px screen), so on a Band 9 (192 × 490) everything is 192 / 212 of its size and fits across. Heights scale by the same factor, so a Band 9's screen is 490 × 212 / 192 = 541 px high in our layout, not 520: a taller capsule.

`shared/screen.js` reads the screen size with `@system.device` `getInfo` and, on a capsule taller than the Band 10's, gives the page that height. The pill's round ends are the same shape at any height, so:
- Navigate keeps everything under the clock where it was and moves what sits in the bottom end (progress dots, arrival line, labels) down by the difference;
- QR codes centres codes in the taller page and gives barcodes the extra height.

When `getInfo` is missing, fails, or reports something that isn't a capsule (round and square watches, 336 × 480 and the like), the apps keep the Band 10 layout. On a Band 9 that leaves about 20 px unused at the bottom, as before 0.8.0 (Navigate) / 0.3.0 (QR codes). Round and square screens would need their own layout (`@media (shape: …)` or a page per shape); they're not supported.

2D codes keep whole layout px per module. On a Band 9 a module is 0.906 screen pixels per layout px, so modules come out 3 or 4 pixels wide in an even grid (4 layout px ≈ 3.6 pixels).

The launcher icon (manifest `icon`) is `common/icon-128.png`, 128 × 128, the size of the toolkit's own Vela app template. The Band 9 draws it at its pixel size: the earlier 192 × 192 icon filled its whole width. 128 px is a cautious guess, not a size matched to the stock icons.

Not yet seen on a band: `@system.device` `getInfo` (and its `screenWidth` / `screenHeight`), the taller-page layout, and the 128 px icon on either band. Until checked, the Band 10 layout is the one confirmed.

On the Redmi Watch 5 Lite, a user reported that installing a band app fails with an error. We don't know why yet; the device registry marks band apps as failing there (`bandAppsFail`).

## Talking to the phone

Apps talk to OpenMemeBand through `@system.interconnect`. On the wire that's type 20 (docs/protocol/spec-watchfaces-apps.md §2.3):
- 20/4 opens an app.
- Each time an app starts, the band asks whether its phone side is there (20/6), and the phone says yes (20/7, status 1). Until then `send` fails with 1006 "not connected".
- 20/8 carries phone → band messages and 20/9 band → phone messages, with no acks.

Payloads are UTF-8 JSON with a `t` field naming the message. On the band, `onmessage` gets `{data: "<the JSON text>"}`.

The band drops what an app sends in its first moments (the probe lost its first two messages; Navigate's `hello` once never arrived). So every app opens its link with `bandapp/shared/link.js`:
- the app sends `hello` right away, every 1.5 s, and whenever a phone message arrives, at most 6 times per connection, until the phone answers `welcome`;
- the phone (`BandAppLink.kt`) answers every `hello` from our apps with `welcome`, then hands the `hello` to the app's handler;
- the page passes in `require('@system.interconnect')`, since the toolkit only maps `@system` modules inside the app's own folder.

`import { createLink } from '../../../../shared/link.js'` from a page; `createLink(interconnect, {hello, onMessage, onOpen, onClose})` returns `{send, stop}`.

Seen on a Band 10 (firmware 3.2.7, Vela 3.6.1, API level 2):
- no `system.fetch`, so the phone is the only way to get data;
- `getReadyState` keeps saying 2 even after `onopen`, so go by `onopen`;
- `diagnosis` isn't there.

### Navigate's messages

| Direction | `t` | Fields |
|---|---|---|
| phone → band | `nav` | `d` distance to the next step, `i` instruction or road, `e` arrival line(s), `p` trip progress 0–100 (−1 if unknown), `k` arrow key, `tc` (0.7.0, when Maps colours its trip bar by traffic) 15 colours, one per progress dot, `""` where traffic is normal, `v` (0.9.0) vibration cue code (`l`/`r`/`u`/`s`/`a`) when the band should play it via `@system.vibrator`, or `""` when the phone handles vibration via `2/59` (or vibration is off); plus `g` when the arrow changes: 32 rows of 8 hex digits, a 1-bit 32 × 32 arrow drawn with blocks |
| phone → band | `end` / `idle` | Directions finished (Navigate closes 8 s later; optional `v` cue code for arrival fallback in 0.9.0) / none running |
| phone → band | `clock` | `o` the phone's UTC offset in minutes, `h24` its 12/24-hour setting; sent with each hello, for the clock at the top (0.6.0) |
| band → phone | `hello` | App opened: send the current step (answered with `welcome`, see above) |
| band → phone | `need` | Got a new arrow key without its picture: resend |

Navigate 0.1.0 also took a PNG and showed it as a `data:` URI image, which froze the Band 10. Don't load images sent from the phone that way.

Navigate 0.3.0 uses the Halo design: the arrow on a 180 px round plate that turns green within 50 m (150 ft) of the turn, the distance split into a big number and its unit, a 15-dot progress arc in the bottom of the pill, and screens for waiting, idle, arrived and phone disconnected. Its status icons are PNGs bundled in the rpk (`src/common/status/`), the first bundled images we ship.

The turn is always Maps' own arrow. Navigate 0.4.0–0.4.2 tried our own bundled turn icons chosen from the instruction text; they were removed in 0.5.0 because reading the text can pick the wrong turn, while Maps' picture can't. Turn vibration classification (0.9.0) follows the same rule: Maps' 32 × 32 arrow bitmap is authoritative for turn direction, and instruction text is only used for arrival phrasing (in the live-update layout) or when no arrow bitmap is available.

Bundled PNGs must be truecolour with an alpha channel (RGBA). The band draws a palette PNG's transparent pixels black (Navigate 0.4.0 showed black squares behind every icon). `nav/design/render-status-icons.mjs` writes RGBA. The band also seems to keep an image it has drawn by its path, even across a reinstall: after 0.4.1 replaced the palette PNGs, the start icon (seen under 0.4.0) still had its black box while new ones were fine. So when bundled images change, move them to a new path (0.4.2 renamed `icons/` to `status/`).

### QR codes' messages

| Direction | `t` | Fields |
|---|---|---|
| band → phone | `hello` | App opened (`v` 1, the protocol version); answered with `welcome`, then `list` |
| phone → band | `list` | `c`: the whole list in order, at most 30 `{i id, n name, r revision}`. The band keeps it as its index, deletes saved codes whose id isn't in it, and asks for the rest with `need`. A rename only changes `n`, so it never makes the band refetch |
| band → phone | `need` | `i`: ids the band has no code for, or an older revision of. Asked again 4 s later for those still missing, at most 3 times per `list`; also when a code that should be saved turns out to be missing as it's opened |
| phone → band | `code` | `i`, `r`; `k` `m` (2D matrix, square modules) or `b` (1D barcode, turned so the bars run across: `w` 1, one row per module); `w` × `h` modules; `g` the bitmap, `h` rows of ceil(`w`/4) hex digits, most significant bit leftmost, 1 = dark, rows run together; `x` (optional) the text under a barcode. For `m` the phone includes the quiet zone; for `b` the band adds it above and below |
| phone → band | `show` | `i`: open that code now (sent after the phone opens the app from "Show on band"); if its `code` hasn't come yet it shows "Getting it from your phone…" until it does |

The band saves the index as `idx`, each code as `c.<id>` (the `code` message's fields as JSON) and `have`, `{id: revision}` of the codes it has saved, in `@system.storage`. Without storage it works from what the phone sends while it's open. Names and contents are only shown, never sent back.

Codes are drawn like Navigate's arrow: black blocks on a white panel, one per run of dark modules, a run identical to the one in the row above merged into it. 2D codes get floor(200 / `w`) px modules; barcodes 180 px bars, floor(288 / `h`) px each on a Band 10 (the 320 px panel less its 16 px quiet zones; a taller page adds its extra height). A random-looking QR needs about 100 blocks at version 3 (29 modules with the quiet zone) and about 770 at version 10 (65), so the phone keeps codes small: it refuses a 2D code whose modules would be under 4 px (anything bigger than a version 7 QR code, 45 modules) and a barcode whose bars would be under 2 px (more than 154 modules). It encodes QR codes at the lowest error correction, which gives the biggest modules.

### Google Maps' notification

Two layouts, both handled in `MapsNavigation.kt`:
- **Live update** (Android 16+, the layout on our test phone): category `navigation`, `ProgressStyle` template, `android.text` empty. The distance to the next step is `android.shortCriticalText` (the status-bar chip; sometimes empty), the instruction is the title, the arrival line is the sub-text (no "·"), and `android.progress` / `android.progressMax` is how far along the trip is.
- **Older**: distance in the title, road in the text, "13 min · 4.6 km · 11:55 ETA" in the sub-text.

Either way the turn is only in the large icon.
