# Band apps

Quick apps (`.rpk`) for the Xiaomi Smart Band 10, written for Xiaomi's Vela JS framework and built with Xiaomi's open `aiot-toolkit` (ISC).

| Folder | App | What it's for |
|---|---|---|
| `probe/` | OMB Probe (`club.touchtech.openmemeband.probe`) | Reports which system modules the band gives apps, and tests messages with the phone, keep-screen-on and screen-off behaviour |
| `nav/` | Navigate (`club.touchtech.openmemeband.nav`) | Google Maps turn-by-turn directions. The phone opens it when directions start; it keeps the screen on and buzzes at each new turn |

## Building

CI builds every app on each push and attaches the `.rpk` to the pre-release next to the APK. On `main` it signs with our release key (repo secrets `RPK_SIGN_PRIVATE_PEM` and `RPK_SIGN_CERT_PEM`); elsewhere it uses the toolkit's debug key. Keep using the same key: the band may refuse to update an app whose certificate changed.

To check a change compiles: `npm ci --ignore-scripts && npx aiot build` inside the app's folder.

## Talking to the phone

Apps talk to OpenMemeBand through `@system.interconnect`. On the wire that's type 20 (docs/protocol/spec-watchfaces-apps.md §2.3):
- 20/4 opens an app.
- Each time an app starts, the band asks whether its phone side is there (20/6), and the phone says yes (20/7, status 1). Until then `send` fails with 1006 "not connected".
- 20/8 carries phone → band messages and 20/9 band → phone messages, with no acks.

Payloads are UTF-8 JSON with a `t` field naming the message. On the band, `onmessage` gets `{data: "<the JSON text>"}`.

Seen on a Band 10 (firmware 3.2.7, Vela 3.6.1, API level 2):
- no `system.fetch`, so the phone is the only way to get data;
- `getReadyState` keeps saying 2 even after `onopen`, so go by `onopen`;
- `diagnosis` isn't there.

### Navigate's messages

| Direction | `t` | Fields |
|---|---|---|
| phone → band | `nav` | `d` distance to the next step, `i` instruction or road, `e` arrival line(s), `p` trip progress 0–100 (−1 if unknown), `k` arrow key; `a` the bundled maneuver icon's id when the instruction names the turn (when Navigate 0.4.0 or later is installed, or its `hello` said `icons` ≥ 1; the band often drops what an app sends in its first moments, so the phone can't rely on `hello`); otherwise `g` when the arrow changes: 32 rows of 8 hex digits, a 1-bit 32 × 32 arrow drawn with blocks |
| phone → band | `end` / `idle` | Directions finished (Navigate closes 8 s later) / none running |
| band → phone | `hello` | App opened: send the current step. `icons`: version of the maneuver icon set it bundles (0.4.0: 1) |
| band → phone | `need` | Got a new arrow key without its picture: resend |

Navigate 0.1.0 also took a PNG and showed it as a `data:` URI image, which froze the Band 10. Don't load images sent from the phone that way.

Navigate 0.3.0 uses the Halo design: the arrow on a 180 px round plate that turns green within 50 m (150 ft) of the turn, the distance split into a big number and its unit, a 15-dot progress arc in the bottom of the pill, and screens for waiting, idle, arrived and phone disconnected. Its status icons are PNGs bundled in the rpk (`src/common/status/`), the first bundled images we ship.

Navigate 0.4.0 bundles 42 maneuver icons (`src/common/turns/<id>.png`, and `<id>-dark.png` for the green plate), drawn from the SVGs in `nav/design/maneuvers/` by `nav/design/render-maneuvers.mjs` (`node bandapp/nav/design/render-maneuvers.mjs`; it also writes `maneuvers-sheet.png` for review). The phone picks the id from the English instruction (`Maneuvers.kt` in `protocol`, rules in `nav/design/maneuvers.md`), with clockwise roundabouts and right-hand U-turns where traffic drives on the left. Roundabout exits without a named direction use the numbered icons (1–8). When nothing matches, the grid arrow from Maps' picture is used as before.

Bundled PNGs must be truecolour with an alpha channel (RGBA). The band draws a palette PNG's transparent pixels black (Navigate 0.4.0 showed black squares behind every icon). Both render scripts in `nav/design/` write RGBA. The band also seems to keep an image it has drawn by its path, even across a reinstall: after 0.4.1 replaced the palette PNGs, the start icon (seen under 0.4.0) still had its black box while new ones were fine. So when bundled images change, move them to a new path (0.4.2 renamed `maneuvers/` to `turns/` and `icons/` to `status/`).

### Google Maps' notification

Two layouts, both handled in `MapsNavigation.kt`:
- **Live update** (Android 16+, the layout on our test phone): category `navigation`, `ProgressStyle` template, `android.text` empty. The distance to the next step is `android.shortCriticalText` (the status-bar chip; sometimes empty), the instruction is the title, the arrival line is the sub-text (no "·"), and `android.progress` / `android.progressMax` is how far along the trip is.
- **Older**: distance in the title, road in the text, "13 min · 4.6 km · 11:55 ETA" in the sub-text.

Either way the turn is only in the large icon.
