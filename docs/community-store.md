# Community face store

Anyone can make a Band 10 watch face with their own AI agent, check an exact preview, install it, and optionally publish it to the community store, a website that OpenMemeBand opens to browse and install faces. Faces come first. Band apps (`.rpk`) come later.

## Parts

| Part | Where | Job |
|---|---|---|
| **Facekit** | `facekit/` | CLI and library for Node 22.18+ or Bun (developed with Bun). It turns an HTML/CSS face design into a `.face` file, renders previews from the built file, and publishes to the store. It ships an agent skill (`facekit/skill/SKILL.md`) |
| **Store** | `https://store.omb.touchtech.club` (a separate, private repo) | The store website and its API: browsing, publisher accounts and tokens, submissions, moderation, downloads, counts |
| **App** | `app/` | Shows the store website in a WebView and installs faces on the band through a small JavaScript bridge (§5) |

No binary uploaded by a stranger ever reaches a band. The store only serves faces that the builder made from source.

## 1. Face source project (what an agent writes)

```
my-face/
  face.json      metadata + styles
  main.html      the normal face: 212×520, or each target's size when "responsive" is true
  aod.html       optional always-on face (keep it small and mostly black)
  assets/        images and fonts the HTML uses (relative paths only)
```

`face.json` (validated by `facekit/schema/face.schema.json`):

```jsonc
{
  "formatVersion": 1,
  "name": "Glacier Classic",
  "description": "Big clock over a glacier, with sleep and steps rings.",
  "author": "OpenMemeBand",
  "license": "CC-BY-4.0",            // SPDX id, or "All rights reserved"
  "tags": ["minimal", "nature"],
  "version": "1.2.0",
  "id": "918407665",                 // 9-digit band ID; `facekit build --id` overrides it, and the store always assigns its own
  "targets": ["band-212x520", "band-192x490"], // optional; default ["band-212x520"] (Smart Band 10 / 11)
  "responsive": true,                // optional; render the page at each target's own size instead of scaling 212×520
  "store": { "slug": "glacier-classic" },   // written by `facekit publish` after the first publish
  "styles": [                        // optional; each style = CSS custom properties applied to :root
    { "name": "Blue",  "vars": { "--accent": "#9adbff" } },
    { "name": "Ember", "vars": { "--accent": "#ff8a4c" } }
  ]
}
```

Targets are the screens a face builds for: `band-212x520` (Smart Band 10, 11), `band11-212x520` (Band 11 full-size editor), `band-192x490` (Smart Band 9), `band-336x480` (Smart Band 9 Pro, 10 Pro) and `watch-432x514` (Redmi Watch 5, 6). The list lives in `facekit/targets.json`. The app requests `band-212x520` for both the Band 10 and 11. Include it for store builds. Both 212×520 targets support Lua, and watch targets need `"responsive": true`.

The HTML is static: no scripts and no network. Live parts are marked with `data-omb` attributes, described in `facekit/README.md`. The build hides the live parts to render the background. It then renders each live part's glyphs and frames in that element's own style, and lays them out where the element sits.

## 2. `facekit build` output (the builder's contract)

```
facekit build <projectDir> [--id <9 digits>] [--target <id>] [--out <dir>]   (default out: <projectDir>/dist)
```

Builds every target in `face.json` `"targets"` (or only `--target`). Each target that builds gets its own folder:

```
dist/
  report.json
  <target>/
    face.face  preview-<n>.png  preview-aod.png  sheet.png  frames.png
```

| File | What |
|---|---|
| `<target>/face.face` | The installable face for that target's devices: all styles in one file |
| `<target>/preview-<n>.png` | Style *n* (0-based) as the device draws it, decoded from that `face.face`, at the target's screen size and cut to its shape |
| `<target>/preview-aod.png` | The AOD face, if there is one |
| `<target>/sheet.png` | Contact sheet: every style, AOD, and the wide-value and 12 h/24 h cases |
| `<target>/frames.png` | Every image and frame in the file on a grid, for moderation, so nothing can hide in a frame that the previews never show |
| `report.json` | One for the whole build; see below |

There is no `face.face` at the top of `dist/`. A face file suits only its own target's devices, so a reader always picks one from a target folder.

```jsonc
// report.json
{
  "formatVersion": 2,
  "id": "918407665", "name": "Glacier Classic", "version": "1.2.0",
  "styles": ["Blue", "Ember"], "hasAod": true,
  "size": 2712345, "sha256": "<hex of the first built target's face.face>",
  "files": ["band-212x520/face.face", "band-212x520/preview-0.png", "…", "band-192x490/face.face", "…"],
  "warnings": ["…"], "errors": [],
  "targets": [
    { "id": "band-212x520", "ok": true, "errors": [], "warnings": [], "size": 2712345, "sha256": "<hex>" },
    { "id": "band-192x490", "ok": true, "errors": [], "warnings": ["…"], "size": 2601234, "sha256": "<hex>" }
  ]
}
```

- `targets` has one entry per target the build tried, in `face.json` order. `ok` means `<target>/face.face` was written; `size` and `sha256` describe it (0 and `null` when not).
- The top-level `size` and `sha256` are those of the first target that built, and `files` lists paths relative to `dist/`.
- The top-level `warnings` and `errors` hold the project's own messages once, plus every target's, prefixed `"<target>: "` when there are several targets.

A target that fails doesn't stop the others. Exit code 0 means at least one target built. When it is not 0, `report.json` still exists and lists `errors`. A face may have at most 8 styles, and each target's file at most 6 MB.

## 3. How the store builds

The store never serves an uploaded binary. It rebuilds every submitted source project with `facekit build` (§2), in a sandbox with no network, using a band ID it assigns. Then it moderates the result.

## 4. Store API

Base: `https://store.omb.touchtech.club`. JSON in and out. Errors are `{ "error": "<code>", "message": "…" }`.

**Who's calling.** Browsing needs nothing. Publishing sends `Authorization: Bearer omb_pub_…`, or nothing for an anonymous first publish. The store website signs publishers in with a session cookie (GitHub or Google). The app's store screen adds `x-omb-device: <random ID>` (§6) to the calls that count installs and likes.

### Browsing

| Method & path | Purpose |
|---|---|
| `GET /v1/config` | Which sign-in providers the store offers |
| `GET /v1/faces?q&tag&sort&purity&publisher&featured&page&limit` | Listed faces, 24 a page by default (max 60). `sort`: `popular` (default), `new`, `likes`, `installs`. `purity`: `sfw` (default), `sketchy`, `all`. → `{faces, page, more}` |
| `GET /v1/faces/:slug` | One face: everything in a list card plus description, licence, `versionId`, `bandId`, `previousBandIds`, size, SHA-256, file and preview URLs. With a device ID it adds `viewer: {installed, installedVersionId, liked}` |
| `POST /v1/faces/:slug/view` | Counts a view (no ID; the website sends it once per browser session) |
| `PUT` / `DELETE /v1/faces/:slug/like` | Like or unlike. Needs a device ID that has installed the face, else `403 not_installed` |
| `POST /v1/installs` `{versionId}` | Records that this device installed a version. The first install of a face counts; later ones only move the device to the new version |
| `POST /v1/lookup` `{bandIds}` | For band IDs on a band: which store face each belongs to, whether it's the current version, and the latest band ID |
| `GET /v1/tags?purity` | Popular tags |
| `GET /v1/publishers/:id` | A publisher's name, picture and totals |
| `POST /v1/reports` `{versionId, reason, note?}` | Report a face. `reason`: `nsfw`, `hate`, `illegal`, `spam`, `copyright`, `broken`, `other` |
| `GET /f/:versionId/:file` | `face.face`, `preview-*.png`, `preview-aod.png`, `sheet.png` of a listed version. Immutable, cached a year. Fetching `face.face` counts a download |

Each face card has `slug, name, author {id, name, image}, tags, featured, sketchy, version, styles, preview, aodPreview, stats {views, downloads, installs, likes}, publishedAt, updatedAt`.

### Publishing

| Method & path | Auth | Purpose |
|---|---|---|
| `POST /v1/faces` multipart `source` (zip) | token, session or none | New face. → `{slug, versionId, status, publisherId, token}`. With no auth the store creates an anonymous publisher and `token` is its new token, shown only this once; otherwise `token` is `null` |
| `POST /v1/faces/:slug/versions` multipart `source` | owner | New version of a face |
| `GET /v1/versions/:id` | owner | Status, moderation result, preview URLs, build log URL |
| `POST /v1/versions/:id/appeal` `{message}` | owner | Sends a rejected version to human review, once |
| `GET /v1/me` | token or session | Publisher, whether it's anonymous, its faces and their versions |
| `PATCH /v1/me` `{name}` | token or session | Rename |
| `PATCH /v1/me/faces/:slug` `{sketchy}` | owner | Mark a face sketchy, or not |
| `DELETE /v1/me/faces/:slug` | owner | Delete a face and its files |
| `POST /v1/me/claim` `{token}` | session | Moves an anonymous publisher's faces and tokens into the signed-in account |
| `GET` / `POST /v1/me/tokens`, `DELETE /v1/me/tokens/:id` | session | List, make (up to 10) and revoke tokens |
| `DELETE /v1/me` | session | Delete the account with its faces and tokens |

**Accounts are optional and only for publishers.** Publishing without a token is anonymous. To own those faces in an account, sign in on the store website with GitHub or Google and claim them with the token (`https://store.omb.touchtech.club/claim#token=…`); the token keeps working. Tokens can also be made on the website and given to Facekit as `OMB_PUBLISHER_TOKEN`.

Version status: `queued → building → moderating → live | review | rejected`, or `failed` if the build failed, the builder couldn't be reached after several retries, or the build didn't finish within 30 minutes. A submission can also get `503 busy` when the store can't start the build; send it again later. Each version gets a fresh 9-digit band ID that is unique across the store, because the band won't replace a face whose ID it already has.

### Moderation and purity

Every built version is checked automatically: its sheet, every image frame and its text. A version then goes `live`, to human `review`, or is `rejected` with the reason. Appeals, and versions with several open reports, go to human review. A version under review stays hidden until it is decided, except that a reported version stays visible until then.

Brands and well-known characters are allowed as fan work. Sexual, hateful and illegal content is not. Faces that are suggestive, crude or edgy are allowed but marked **sketchy** (the term comes from wallhaven). Lists show only `sfw` faces unless the viewer turns sketchy faces on. The check, the publisher or a moderator can mark a face sketchy.

## 5. The app and the store website

The app shows the store website in a WebView and gives the page `window.OmbApp`. WebView injects it only into top-level pages from `https://store.omb.touchtech.club` (`WebViewCompat.addWebMessageListener` with that origin as the only allowed one), so a frame from another origin, such as an embed, never gets it. On a WebView too old for this, the store opens without `OmbApp`, and the page should say that installs need an Android System WebView update. The WebView's user agent ends in ` OpenMemeBand/<app version>`, so the page can tell it's in the app either way; download counting only matches user agents that start with `OpenMemeBand`, so this suffix doesn't count.

`OmbApp` is a message channel. The page posts a JSON string with `OmbApp.postMessage(…)` and listens with `OmbApp.addEventListener('message', e => …)`, where `e.data` is a JSON string:

- **Requests** from the page: `{"id": 1, "method": "…", "params": {…}}`. The app answers each with `{"id": 1, "result": …}`.
- **Events** from the app: `{"event": "…", "detail": …}`. The app can only send them once the current page has posted at least once, so post a request (for example `theme`) as soon as the page loads.

| Method | Result |
|---|---|
| `deviceId` | The app's random store ID (§6) |
| `bandConnected` | Whether a band is connected |
| `installedBandIds` | Array of the band IDs of faces on the band, so the page can mark installed faces and updates (`POST /v1/lookup`) |
| `faceTarget` | `{"target": "band-212x520", "device": "Xiaomi Smart Band 10"}`: the face build the saved band installs (see `facekit/targets.json`). `target` is `null` when no build fits the band, and both are `null` when no band is saved. The app never answers a bare `null`; an app older than face builds does (unknown method), so treat that as `band-212x520` |
| `theme` | `"light"` or `"dark"`: the app's theme now. Use it over `prefers-color-scheme`, which only reflects the theme when the WebView was made |
| `install` | `params` is `{slug, versionId, bandId, previousBandIds, file, sha256, name, preview, target}`; `target` is the face build `file` is (a missing one means `band-212x520`), and the app refuses a build that isn't its band's; `file` must be on `https://store.omb.touchtech.club/` and `sha256` (64 hex digits) is required. The result is `{"ok":true}` when the install starts, or `{"ok":false,"error":"…"}` when it can't (bad request, no band connected, another install running). The app then downloads the face to its cache without following redirects, checks its SHA-256 and installs it; a cached copy with the same SHA-256 is reused. `previousBandIds` are the face's older band IDs, so the app can treat it as an update: once the new face is current, it deletes the older versions it uploaded itself to the same band as the same face. A face the band already had (same band ID) counts as installed but isn't noted as the store face, and an update then deletes nothing. A note goes when the app deletes that face or uploads another file with its ID. Any other older version stays on the band, and the app tells the user so |
| `openExternal` | `params` is `{url}`; opens an `http(s)` link in the browser, for sign-in. The result is `null` |

An unknown method answers `null`.

| Event | Detail |
|---|---|
| `install` | `{versionId, state: downloading \| sending \| done \| failed, progress?, error?}` |
| `band` | `{bandConnected, installedBandIds, faceTarget}`, when the connection, the faces on the band or the saved band change |
| `theme` | `"light"` or `"dark"`, when the app's theme changes. The app keeps the page open, so the page should switch its colours |

When the app answers `ok` to `install`, the page calls `POST /v1/installs`, so an install counts when it starts. That is what allows the device to like the face.

Outside the app, store links open in the app when it's installed (Android App Links). In a phone browser, install buttons hand the page to the app with an `intent://` link and fall back to a page with the APK download. On a computer, install shows a QR code for the phone and a direct `.face` download.

Faces and band apps that don't come through the store (picked as a file, opened from another app, or downloaded with Install from a link) ask first, with Install or Cancel: "Install this face?", or "Install this app?" for an app. A face that runs a script says so. Store installs through `window.OmbApp` don't ask, nor do the band apps that come with the app, and a store page link pasted into Install from a link opens that page.

The "Design your own face" sheet in the app shows AI apps by their icons. An installed app's icon comes from the phone. For one that isn't installed, and only while the store is turned on, the app loads `https://store.omb.touchtech.club/app-icons/<key>.webp` (keys: `t3-code`, `dots`, `duet`, `gemini`, `grok-bot`, `muse`, `manus`, `openclaw`), at most 256 KB with no redirects, cached for a week. Otherwise it shows the name's first letter. The store keeps those icon files; the app repo has none.

The app and the store website both show the same "make a face with AI" prompt, which points an AI agent at `https://store.omb.touchtech.club/facekit.md` (the Facekit skill). In the app it's on Faces & apps, works with the store turned off, and lives in `AiFaceSheet.kt` as `aiFacePrompt`. When the app knows the saved band's model and Facekit target it names them; otherwise, as on the website, the prompt asks the agent to find out which device the user has. The website shows that unknown-device text: change both copies together.

## 6. Privacy

- Browsing and installing need no account. Accounts exist only for publishers who want one.
- The app's store screen sends a random ID that the app makes for the store and nothing else: it is not tied to the band, the phone or an account. It stays the same until the app's data is cleared or the app is uninstalled; turning the store off clears only the website's cookies and storage. The store keeps only a keyed hash of it, to count one install and one like per device and to show what this device installed and liked.
- To show which store faces are on the band and which have updates, the page sends the band IDs of the faces on the band to `POST /v1/lookup`. The store doesn't keep them.
- To list faces that fit the band, the page asks for the saved band's face build (`target`, such as `band-212x520`, which names a screen size). The store uses it to pick builds and doesn't keep it.
- Views are counted per face and day with no ID. Downloads are counted when `face.face` is fetched.
- No ads and no third-party analytics. The store's own counts are per face and per day.
- IP addresses are used for rate limiting. The store's database doesn't keep them, except on a publisher's sign-in session.
- A publisher's name and picture are public; their email address is not.
