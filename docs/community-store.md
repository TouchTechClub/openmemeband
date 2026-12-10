# Community face store

Anyone can make a Band 10 watch face with their own AI agent, check an exact preview, install it, and optionally publish it to a store that OpenMemeBand can browse and install from. Faces come first. Band apps (`.rpk`) come later, using the same index.

## Parts

| Part | Where | Job |
|---|---|---|
| **Facekit** | `facekit/` | Node 22 CLI and library. It turns an HTML/CSS face design into a `.face` file, renders previews from the built file, and publishes to the store. It ships an agent skill (`facekit/skill/SKILL.md`) |
| **Store** | `https://store.omb.touchtech.club` (its backend is a separate, private repo) | Publisher tokens, submissions, moderation, the public index and downloads |
| **App** | `app/` | Band → Faces & apps → Community: browse, preview, install, update, report |

No binary uploaded by a stranger ever reaches a band. The store only serves faces that the builder made from source.

## 1. Face source project (what an agent writes)

```
my-face/
  face.json      metadata + styles
  main.html      the 212×520 normal face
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
  "store": { "slug": "glacier-classic" },   // written by `facekit publish` after the first publish
  "styles": [                        // optional; each style = CSS custom properties applied to :root
    { "name": "Blue",  "vars": { "--accent": "#9adbff" } },
    { "name": "Ember", "vars": { "--accent": "#ff8a4c" } }
  ]
}
```

The HTML is static: no scripts and no network. Live parts are marked with `data-omb` attributes, described in `facekit/README.md`. The build hides the live parts to render the background. It then renders each live part's glyphs and frames in that element's own style, and lays them out where the element sits.

## 2. `facekit build` output (the builder's contract)

```
facekit build <projectDir> [--id <9 digits>] [--out <dir>]   (default out: <projectDir>/dist)
```

Writes:

| File | What |
|---|---|
| `face.face` | The installable face: all styles in one file |
| `preview-<n>.png` | Style *n* (0-based) as the band draws it, decoded from `face.face`, 212×520, pill-masked |
| `preview-aod.png` | The AOD face, if there is one |
| `sheet.png` | Contact sheet: every style, AOD, and the wide-value and 12 h/24 h cases |
| `frames.png` | Every image and frame in the file on a grid, for moderation, so nothing can hide in a frame that the previews never show |
| `report.json` | See below |

```jsonc
// report.json
{
  "formatVersion": 1,
  "id": "918407665", "name": "Glacier Classic", "version": "1.2.0",
  "styles": ["Blue", "Ember"], "hasAod": true,
  "size": 2712345, "sha256": "<hex of face.face>",
  "files": ["face.face", "preview-0.png", "preview-1.png", "preview-aod.png", "sheet.png", "frames.png"],
  "warnings": ["…"], "errors": []
}
```

Exit code 0 means the face built. When it is not 0, `report.json` still exists and lists `errors`. A face may have at most 8 styles and at most 6 MB.

## 3. How the store builds

The store never serves an uploaded binary. It rebuilds every submitted source project with `facekit build` (§2), in a sandbox with no network, using a band ID it assigns. Then it moderates the result.

## 4. Store API

Base: `https://store.omb.touchtech.club`. JSON in and out. Errors are `{ "error": "<code>", "message": "…" }`. Publisher calls send `Authorization: Bearer omb_pub_…`.

| Method & path | Auth | Purpose |
|---|---|---|
| `POST /v1/publishers` `{displayName}` | none, rate-limited | → `{publisherId, token}`. The token is shown once; only its SHA-256 hash is stored |
| `GET /v1/me` | token | Publisher, email status, faces with each version's status |
| `POST /v1/me/token/rotate` | token | → `{token}`; the old token stops working |
| `POST /v1/me/email` `{email}` | token | Sends a verify link (optional; used for recovery) |
| `GET /v1/auth/verify?code=…` | link | Marks the email verified |
| `POST /v1/auth/recover` `{email}` | none, rate-limited | Sends a recovery link if the email is verified |
| `GET /v1/auth/recover?code=…` | link | HTML page with a button; opening the link changes nothing, since mail scanners open links |
| `POST /v1/auth/recover/confirm` (form `code`) | link code | Shows a new token; the old one stops working |
| `POST /v1/faces` multipart `source` (zip) | token | New face. → `{slug, versionId, status}` |
| `POST /v1/faces/:slug/versions` multipart `source` | token, owner | New version of an existing face |
| `GET /v1/versions/:id` | token, owner | Status, moderation scores, preview URLs, build log URL |
| `POST /v1/versions/:id/appeal` `{message}` | token, owner | Sends a rejected version to human review |
| `GET /v1/index` | public, cached | The app's catalogue (below) |
| `GET /f/:versionId/:file` | public for live versions | `face.face`, `preview-*.png`, `sheet.png`. Immutable, cached a year |
| `POST /v1/reports` `{versionId, reason, note?}` | none, rate-limited | Report from the app |

Version status: `queued → building → moderating → live | review | rejected`, or `failed` if the build failed, the builder couldn't be reached after several retries, or the build didn't finish within 30 minutes. A submission can also get `503 busy` when the store can't start the build; send it again later. Each version gets a fresh 9-digit band ID that is unique across the store, because the band won't replace a face whose ID it already has.

### Moderation

Every built version is checked automatically: its sheet, every image frame and its text. A version then goes `live`, to human `review`, or is `rejected` with the reason. Appeals, and versions with several open reports, go to human review. A version under review stays hidden until it is decided, except that a reported version stays visible until then.

### `GET /v1/index`

```jsonc
{
  "formatVersion": 1,
  "generatedAt": "2026-12-06T12:00:00Z",
  "faces": [{
    "slug": "glacier-classic",
    "name": "Glacier Classic",
    "description": "…",
    "author": { "id": "pub_…", "name": "OpenMemeBand" },
    "tags": ["minimal"], "license": "CC-BY-4.0", "featured": true,
    "version": "1.2.0", "versionId": "ver_…",
    "bandId": "712345678",
    "previousBandIds": ["712345001"],          // band IDs of this face's older versions: the app offers an update when one is on the band
    "styles": ["Blue", "Ember"], "hasAod": true,
    "size": 2712345, "sha256": "<hex>",
    "file": "https://store.omb.touchtech.club/f/ver_…/face.face",
    "previews": ["https://…/preview-0.png", "https://…/preview-1.png"],
    "aodPreview": "https://…/preview-aod.png",  // or null
    "publishedAt": "…", "updatedAt": "…"
  }]
}
```

## 5. Privacy

- The app only ever makes anonymous GET requests to the index and files, plus a report POST that the user starts. It sends no IDs or account data.
- The store is off until the user turns it on.
- The API doesn't log IP addresses. Rate limiting uses them in memory only.
