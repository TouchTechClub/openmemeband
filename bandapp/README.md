# Band apps

Quick apps (`.rpk`) for the Xiaomi Smart Band 10, written for Xiaomi's Vela JS framework and built with Xiaomi's open `aiot-toolkit` (ISC).

| Folder | App | What it's for |
|---|---|---|
| `probe/` | OMB Probe (`club.touchtech.openmemeband.probe`) | Reports which system modules the band gives apps, and tests messages with the phone, keep-screen-on and screen-off behaviour |
| `nav/` | Navigate (`club.touchtech.openmemeband.nav`) | Google Maps turn-by-turn directions. The phone opens it when directions start; it keeps the screen on and buzzes at each new turn |
| `qr/` | QR codes (`club.touchtech.openmemeband.qr`) | QR codes and barcodes synced from the phone and kept on the band, so they work with the phone away. While one shows, the screen stays on at full brightness |
| `msg/` | Messages (`club.touchtech.openmemeband.msg`) | Replies to phone chats: recent chats that can be answered, the last few messages of one, and suggested replies to send. Nothing is saved on the band |

## Building

CI builds every app on each push and attaches the `.rpk` to the pre-release next to the APK. On `main` it signs with our release key (repo secrets `RPK_SIGN_PRIVATE_PEM` and `RPK_SIGN_CERT_PEM`); elsewhere it uses the toolkit's debug key. Keep using the same key: the band may refuse to update an app whose certificate changed.

CI builds the band apps before the APK and copies Navigate's, QR codes' and Messages' `.rpk` into the APK's assets (`bandapps/omb-nav.rpk`, `bandapps/omb-qr.rpk` and `bandapps/omb-msg.rpk`, from the generated folder `app/build/generated/bandapps`, never committed). The app then suggests them under Faces & apps and installs or updates them from there (QR codes and Messages also from their own screens). A local build has no bundled copy, so it doesn't offer that.

To check a change compiles: `npm ci --ignore-scripts && npx aiot build` inside the app's folder.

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
| phone → band | `nav` | `d` distance to the next step, `i` instruction or road, `e` arrival line(s), `p` trip progress 0–100 (−1 if unknown), `k` arrow key, `tc` (0.7.0, when Maps colours its trip bar by traffic) 15 colours, one per progress dot, `""` where traffic is normal; plus `g` when the arrow changes: 32 rows of 8 hex digits, a 1-bit 32 × 32 arrow drawn with blocks |
| phone → band | `end` / `idle` | Directions finished (Navigate closes 8 s later) / none running |
| phone → band | `clock` | `o` the phone's UTC offset in minutes, `h24` its 12/24-hour setting; sent with each hello, for the clock at the top (0.6.0) |
| band → phone | `hello` | App opened: send the current step (answered with `welcome`, see above) |
| band → phone | `need` | Got a new arrow key without its picture: resend |

Navigate 0.1.0 also took a PNG and showed it as a `data:` URI image, which froze the Band 10. Don't load images sent from the phone that way.

Navigate 0.3.0 uses the Halo design: the arrow on a 180 px round plate that turns green within 50 m (150 ft) of the turn, the distance split into a big number and its unit, a 15-dot progress arc in the bottom of the pill, and screens for waiting, idle, arrived and phone disconnected. Its status icons are PNGs bundled in the rpk (`src/common/status/`), the first bundled images we ship.

The turn is always Maps' own arrow. Navigate 0.4.0–0.4.2 tried our own bundled turn icons chosen from the instruction text; they were removed in 0.5.0 because reading the text can pick the wrong turn, while Maps' picture can't.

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

Codes are drawn like Navigate's arrow: black blocks on a white panel, one per run of dark modules, a run identical to the one in the row above merged into it. 2D codes get floor(200 / `w`) px modules; barcodes 180 px bars, floor(308 / `h`) px each. A random-looking QR needs about 100 blocks at version 3 (29 modules with the quiet zone) and about 770 at version 10 (65), so the phone keeps codes small: it refuses a 2D code whose modules would be under 4 px (anything bigger than a version 7 QR code, 45 modules) and a barcode whose bars would be under 2 px (more than 154 modules). It encodes QR codes at the lowest error correction, which gives the biggest modules.

### Messages' messages

The Band 10 ignores reply flags on normal notifications (docs/protocol/spec-notifications-calls-find.md §1.6), so replies go through this app. The phone (`MessageReplies.kt`) keeps up to 10 chats in memory: notifications from apps the user forwards that have a reply action (a `RemoteInput`), not group summaries or ongoing ones. `i` is a small number the phone gives each chat; it means nothing after the phone app restarts.

| Direction | `t` | Fields |
|---|---|---|
| band → phone | `hello` | App opened (`v` 1); answered with `welcome`, then `list` |
| phone → band | `list` | `c`: chats, newest first, at most 10 `{i id, a app name, n chat name, p last message, one line, ≤ 60 characters, w minutes ago}`. Sent again (1 s after the last change) when chats change, for 10 minutes after a hello. If the open chat isn't in it any more, the band goes back to the list |
| band → phone | `open` | `i`: the chat opened. Answered with `chat`, or with `list` if it's gone |
| phone → band | `chat` | `i`; `m` its last messages, oldest first, at most 5 `{s sender, x text ≤ 200 characters, o 1 when the user wrote it}`; `r` suggested replies, at most 10, each ≤ 60 characters: Android's smart replies, then the app's own choices, then the band's quick replies (without "Answer call"). At most 1500 bytes of text: older messages, then the last replies, are left out to stay under. Sent again while it's open and the chat changes |
| band → phone | `send` | `i`, `r` the reply. The phone fills in the notification's reply field and fires its reply action, then (setting on by default) its mark-as-read action a second later |
| phone → band | `sent` | `i`, `ok` true or false |

The band app asks again for a chat that hasn't come in 5 s (twice in all), shows "Couldn't send" if `sent` hasn't come 10 s after `send`, and "Phone not connected" if no `list` comes within 6 s of starting. Chats are only kept in the page's memory, never in `@system.storage`. The phone never logs names, titles, message or reply text: only counts and results.

### Google Maps' notification

Two layouts, both handled in `MapsNavigation.kt`:
- **Live update** (Android 16+, the layout on our test phone): category `navigation`, `ProgressStyle` template, `android.text` empty. The distance to the next step is `android.shortCriticalText` (the status-bar chip; sometimes empty), the instruction is the title, the arrival line is the sub-text (no "·"), and `android.progress` / `android.progressMax` is how far along the trip is.
- **Older**: distance in the title, road in the text, "13 min · 4.6 km · 11:55 ETA" in the sub-text.

Either way the turn is only in the large icon.
