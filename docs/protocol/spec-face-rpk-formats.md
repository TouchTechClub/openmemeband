# Band 10 face files (`.face` / `.bin`) and quick apps (`.rpk`)

This file covers the file formats only. The install protocol is in [spec-watchfaces-apps.md](spec-watchfaces-apps.md) (§1.7 and §2.4 there summarise these formats).

"Confirmed on a Band 10" means a file built this way installed and drew correctly on a test Band 10. Everything else is marked **Not yet confirmed on hardware**.

---

## 0. Summary

| Question | Answer |
|---|---|
| Which face format does the Band 10 use? | The **`5A A5` family**, starting with **`5A A5 34 12`**. Not zipped. Confirmed on a Band 10 |
| Where is the face ID? | **0x28**, NUL-padded ASCII decimal digits, usually 9 digits. Some files carry a placeholder of all zeros |
| Are face files signed or encrypted? | No. There is no signature, checksum or encryption. Image data is plain or simply RLE-compressed |
| Are `.rpk` files signed? | Yes. Each has a `META-INF/CERT` signature and a signing block made with an RSA certificate. A self-signed certificate of your own works. Confirmed on a Band 10 |
| Can a face be built from scratch? | Yes. Uncompressed BGRA images are the simplest route. See §1.9 |
| Can an app be built from scratch? | Yes, with Xiaomi's `aiot-toolkit` (npm, ISC, runs on Linux) and your own signing key. See §3 |

---

## 1. Face files

### 1.1 Overview

- A face file is a raw binary: not zipped, not encrypted. `.face` and `.bin` are two names for the same thing.
- It is fully compiled. There is no JSON, XML, zip, PNG, font file or script text inside. XML and JSON face descriptions exist only in authoring tools.
- Fonts are digit sprites: an image list of 10 frames, or 11 with a minus sign, all the same size.
- Every reference inside the file is an absolute offset, so a writer can lay out the parts in any order.

### 1.2 Main header (0x00–0xA7)

All integers are little-endian.

| Offset | Size | Field | Values |
|---|---|---|---|
| 0x00 | 4 | Magic | `5A A5 34 12` |
| 0x04 | 3 | Unknown | 0 in single-style faces. Non-zero in multi-style faces (3 works; see §1.6) |
| 0x10 | u32 | Device flags | `0x00000800` |
| 0x16 | u16 | Unknown | 1 in multi-style faces, 0 in others |
| 0x18 | u32 | Colour-table entry count | Usually 0. When non-zero, a table of that many u32 colours sits right after the main header (§1.6) |
| 0x1C | u16 | Face record count | 1 (one face, no AOD), 2 (active + AOD), or 2N for N styles (§1.6) |
| 0x1E | u16 | Style count | 0 with 1 face, 4 with 2 faces. **Must be 14 in a multi-style face**, or the band hides its style picker (§1.6) |
| 0x20 | u32 | Preview image offset | Absolute file offset of an image block (§1.4) |
| 0x24 | u32 | Unknown | 0 |
| 0x28 | ≤ 24 bytes | **Face ID** | ASCII digits, NUL-padded |
| 0x40 | 0x28 bytes | Zero | |
| 0x68 | 0x3C bytes | **Name** | UTF-8, NUL-padded |
| 0xA4 | 4 | Zero | |

- The ID is whatever the face's author chooses. Nothing else in the file refers to it.
- No Band 10 face seen so far uses the localised-name table (`FF FF FF FF` at 0x68, see [spec-watchfaces-apps.md](spec-watchfaces-apps.md) §1.7). In a Band 10 file, the bytes at 0x74/0x78 are just part of the name when the name is 13 bytes or longer.

### 1.3 Face header (0x58 bytes each) and the definition tables

- **Single-style faces:** the face headers follow the main header. Face 0 is at 0xA8 and face 1 (AOD) at 0x100.
- **Multi-style faces:** see §1.6.

| Face-header offset | Field |
|---|---|
| +0x00 | u32 flags: 0, or 0x80000000 in a multi-style face |
| +0x04 | u32 preview offset for this face. On face 0 it equals header 0x20. On an AOD face it is 0 or `FFFFFFFF` (no preview) |
| +0x08 | (count u32, offset u32): **type 0**, base elements (what is drawn, in drawing order) |
| +0x10 | (count, offset): type 1, unused so far |
| +0x18 | (count, offset): **type 2**, single images |
| +0x20 | (count, offset): **type 3**, image lists (digit sprites, weekday strips) |
| +0x28 | (count, offset): type 4, animations |
| +0x30 | (count, offset): type 5, scripts |
| +0x38 | (count, offset): type 6, unknown |
| +0x40 | (count, offset): **type 7**, widgets (data-bound numbers and lists) |
| +0x48 | (count, offset): type 8, editable/customisable items |
| +0x50 | (count, offset): type 9, tap/jump actions |

Unused pairs have count 0, with their offset set to the end of the tables.

**Definition entry** (16 bytes; `count` of them at `offset`):

| Offset | Size | Field |
|---|---|---|
| +0 | u16 | Index within its type |
| +2 | 1 | 0 |
| +3 | 1 | Type (0, 2, 3, 7, … as in the table above) |
| +4 | 4 | 0 |
| +8 | u32 | Absolute offset of the record or resource |
| +12 | u32 | Its length |

**Base element record** (16 bytes; the data a type-0 definition points at):

| Offset | Size | Field |
|---|---|---|
| +0 | 3 bytes LE | Index of the thing drawn |
| +3 | 1 | Its type: 2 = image, 3 = image list, 7 = widget |
| +4 | u16 | x |
| +6 | u16 | y. Origin is top-left on the 212 × 520 canvas |
| +8 | 8 | 0 in plain elements |

**Widget record** (type 7). Bytes +0..+1 are the data source (table below; bytes `08 11` = source 0811 = hour). The high nibble of byte +3 is the widget kind:

- **Digital number (0x1), 20 bytes:**
  - +2: number of digits;
  - +3: low bits are display flags. 0x15 shows the number left-aligned with leading zeros; 0x14 and 0x10 are other alignments with the leading zero hidden. The exact bit mapping is not yet confirmed;
  - +8..+10: the index of the digit image list, and +0x0B: its type (3);
  - the bytes after that are spacing and other fields not decoded yet.
- **Image list (0x2), 16 + 4·n bytes:** then n u32 values that map data values to frames.
- **Pointer (0x3), 32 bytes.** Not yet confirmed on hardware.
- **Progress (0x4), 40 bytes.**

**System history slot** (type 8, 12 bytes). The Band 11 reader selects the system widget layout when bits 4–7 of the little-endian word at +2 are 3. It reads a widget ID instead of a list of local group references.

| Offset | Size | Field |
|---|---|---|
| +0 | u8 | Local option count, zero for this slot |
| +1 | 1 | Unused in the observed record, zero |
| +2 | u16 | Slot type in bits 4–7, other bits zero here |
| +4 | u16 | Firmware widget ID, `0x0c92` for steps history |
| +6 | 2 | Unused in the observed record, zero |
| +8 | u32 | Widget parameter, zero here. Other values are untested |

**Data sources:**

| Source | Meaning | Notes |
|---|---|---|
| 0811 | hour | Follows the band's 12/24-hour setting: in 12-hour mode it gives 1–12. Confirmed on a Band 10 |
| 0813 | AM/PM | Combine with `hour % 12` when a design needs the 24-hour position. Confirmed on a Band 10 |
| 1011 | minute | |
| 1012 | month | |
| 1812 | day | |
| 2012 | weekday | |
| 0841 | battery % | |
| 0821 | steps | |
| 1021 | step-goal % | |
| 0822 | heart rate | |
| 0828 | sleep | Whole **hours slept** last night (7 after a 7 h 53 min night), not a 0–100 score. Confirmed on a Band 10 |
| 2031 | temperature | |
| 3031 | weather condition | |

A typical file order is:
1. main header;
2. face headers;
3. face 0's definition tables, then face 1's;
4. base-element records;
5. widget records;
6. image and image-list data;
7. the preview;
8. AOD data.

### 1.4 Image block (preview, images, image lists)

| Offset | Size | Field |
|---|---|---|
| +0 | 1 | Pixel format ("sign") |
| +1 | 1 | Single image: flags (0 = plain, 4 = compressed). Image list: frame count |
| +2 | 1 | Image list: compression flag |
| +3 | 1 | 0 |
| +4 | u16 | Width |
| +6 | u16 | Height |
| +8 | u32 | Payload length |
| +12 | … | Payload |

Pixel formats:

| Sign | Payload |
|---|---|
| **0x00, flags 0** | Uncompressed 32-bit pixels, 4 bytes each, in the order B, G, R, A. For a list, the frames are stored back to back. A 212 × 520 image has payload 212 × 520 × 4 = 440 960 |
| **0x00, flags 4** | 32-bit pixels, **compressed**. The payload starts `E0 21 A5 5A`, then a u32 = (raw length << 4) \| bytes per unit, then the RLE data |
| **0x10** | A 1024-byte BGRA palette plus one index byte per pixel, usually compressed the same way (1 byte per unit) |

The RLE and the three preview variants are decoded in [face-previews.md](face-previews.md) §1. A writer never needs to compress: faces with only uncompressed images install. Palette (sign 0x10) images also work, including for the preview, and are much smaller. Confirmed on a Band 10.

Preview sizes are usually 212 × 520. Smaller previews with the same 0.41 aspect ratio also occur.

### 1.5 Images on the band's display

Confirmed on a Band 10:
- **Pill shape.** The display is a 212 × 520 pill (corner radius 106). Mask full-screen layers and the preview to that shape. Otherwise the band's face carousel shows them as a square box.
- **16-bit colour.** Smooth gradients show visible colour steps. Dither images to 16-bit colour (RGB565) before reducing them to a palette.

### 1.6 Multi-style faces

One face file can hold several styles (for example colour variants). The user switches between them on the band (long-press the face, then customise). Confirmed on a Band 10.

- The main header has:
  - face record count **2N** at 0x1C (a normal and an AOD record for each of N styles);
  - **u16 0x1E = 14**. With 12, the band hides its style picker. Confirmed on a Band 10;
  - u32 at 0x04 = 3 and u16 at 0x16 = 1.
- Each record is a 0x58-byte face header followed by a 0x48-byte style-name block, so records repeat every 0xA0 bytes.
  - The name block starts with the style's UTF-8 name, NUL-padded.
  - The u32 at +0x44 of the name block is 0 for a normal record and 1 for an AOD record.
  - The face header's first u32 is 0x80000000.
- Optional colour table: when header 0x18 is non-zero, that many u32 colours sit at 0xA8, and the face records start after them.
- Multi-style faces may use the editable (type 8) and jump (type 9) sections.
- A reader that only needs the ID, name and preview can ignore all of this: 0x00–0xA7 is the same in every face.

### 1.7 Face IDs

- **An ID that is already on the band can't be replaced.** The band answers prepare with status 2 ("already installed"), and 4/1 then only switches to its old copy. Give each rebuild a fresh ID. Confirmed on a Band 10.
- **Placeholder IDs.** Some files ship with an ID of all zeros. Two such faces would clash. OpenMemeBand writes a fresh random ID of the same length (first digit non-zero) into bytes 0x28 onward of the copy it sends. Nothing else in the file refers to the ID, and there is no checksum: the upload md5 is computed over the bytes actually sent.

### 1.8 How OpenMemeBand reads a face file

1. If the file is at least 0x80 bytes and starts `5A A5`:
   - the ID is the NUL-terminated string at 0x28, if it is all digits;
   - the name is the NUL-terminated string at 0x68, or, if 0x68 holds `FF FF FF FF`, the first entry of the localised-name table.
2. If it starts `00 00 06 07 00 02 00 01` (v3), it reads only the name. A v3 file has no face ID, so it isn't installed.
3. The first 0x80 bytes go to the log as hex. Face headers hold no personal data.

Stricter bounds are safe for Band 10 files: the ID fits in 0x28–0x3F (up to 24 digits) and the name in 0x68–0xA3.

### 1.9 Building a face by hand

A minimal face is a few hundred lines of code. Using **uncompressed images (sign 0, flags 0)** avoids the only hard part, the RLE.

The pieces, in file order:
1. **Main header, 0xA8 bytes.** Magic `5A A5 34 12`; u32 0x800 at 0x10; face count 1 at 0x1C; 0 at 0x1E; the preview offset at 0x20; a 9-digit ID at 0x28; the name at 0x68.
2. **One face header, 0x58 bytes**, at 0xA8. It holds the preview offset, plus (count, offset) pairs for types 0, 2, 3 and 7. The other pairs are zero, with their offset set to the end of the tables.
3. **Definition tables**, 16-byte entries:
   - base elements: 1 background, then the hour and minute widgets;
   - 1 image (the background);
   - 1 image list (digits 0–9);
   - 2 widgets.
4. **Base-element records**: the background (image 0 at (0, 0)), then widget 0 and widget 1 at their positions.
5. **Widget records**, 20 bytes each: digital number, source 0811 or 1011, 2 digits, flags 0x15, pointing at image list 0 (type 3).
6. **Image data**: the background, 212 × 520 × 4 bytes; the digit list, 10 frames of w × h × 4.
7. **Preview**: an image block of 212 × 520, for example the background with the digits drawn on it.

- The size is about 0.9 MB uncompressed.
- An AOD record is optional. Add it as a second face header with face count 2 and 0x1E = 4.
- Big time digits drawn with proportional fonts in a number widget spread out on the band. Whole pre-rendered strings in an image list look better.
- Not yet confirmed on hardware: the meaning of the widget bytes after +0x0B, and whether every combination of widget flag bits draws as expected.

---

## 2. Quick apps (`.rpk`)

### 2.1 Container

- A plain zip (`PK 03 04`):
  - files are deflated and folders stored;
  - no data descriptors (general-purpose flags 0) and no extra fields;
  - the zip comment holds build-info JSON from the toolkit.
- **Entry order** written by the toolkit:
  1. `META-INF/`
  2. `META-INF/CERT`
  3. `manifest-watch.json`
  4. `manifest.json`
  5. `app.js`
  6. `config-watch.json` (optional)
  7. `META-INF/build.txt`
  8. then the page and resource files.
- **Signing block.** Between the last local entry and the central directory sits a signing block that ends with the 16-byte magic `RPK Sig Block 42` (§2.4). It works like Android's APK Signature Scheme v2.
  - `java.util.zip.ZipInputStream` reads every entry and stops cleanly at the block.

File tree:

```
META-INF/CERT            signature (a nested zip + signing block, §2.4)
META-INF/build.txt       toolkit/node/platform info
manifest.json            app manifest (with packageInfo)
manifest-watch.json      same manifest without packageInfo
app.js                   compiled app entry
pages/<page>/<page>.js   one compiled JS file per page (template + style + script)
common/*.png             images (plain PNG)
```

### 2.2 Code format

- **Plain JavaScript, not bytecode.** Each `.js` is one ES-module function that the runtime calls with its globals.
- The toolkit compiles `.ux` templates and styles into JS.
- Release builds are minified. Debug builds are not, and are about 14 % bigger.
- Images are ordinary PNG files.

### 2.3 `manifest.json`

| Key | Example | Notes |
|---|---|---|
| `package` | `com.example.app` | Required. A dotted ID like a Java package name |
| `name` | `Example` | Required. Display name |
| `versionName` | `1.0.0` | String |
| `versionCode` | 1 | Int. Raise it with each release |
| `minPlatformVersion` | 1000 | Optional |
| `minAPILevel` | 1 | Default 1 |
| `deviceTypeList` | `["watch"]` | Only `watch` is supported |
| `icon` | `/common/icon-128.png` | The launcher icon. OpenMemeBand's apps use 128 × 128, the size of the toolkit's own app template. The band seems to draw it at its pixel size: a 192 × 192 icon filled a Band 9's whole width. 128 is a cautious choice, not yet checked against the stock icons or seen on a band |
| `features` | `[{"name": "system.router"}, {"name": "system.interconnect"}]` | Each system module the app uses |
| `permissions` | `[{"origin": "*"}]` | Optional |
| `router` | `entry` + `pages{name: {component, …}}` | |
| `config.designWidth` | 212 | The width the app was laid out for, in px: 212 for the Band 10, 192 for the Band 9. See §3.1 for how px lengths scale |
| `display.backgroundColor` | `#000000` | |
| `packageInfo` | | Added by the toolkit. Not in `manifest-watch.json` |

A reader can ignore `manifest-watch.json`.

### 2.4 Signature (`META-INF/CERT`)

**`META-INF/CERT` is itself a small zip** with one entry, `hash.json`:
- `{"algorithm":"SHA-256","digests":{"<path>": "<hex>", …}}`;
- it lists every file in the outer zip except folders and `META-INF/CERT`;
- the digests are SHA-256 of the *uncompressed* contents.

**Signing block.** Inside that small zip, just before its central directory:
- u64 block size;
- then key/value pairs (u64 length, u32 ID, value):
  - **ID `0x01000101`**: the signer. It holds the signed data, the signature (SHA-256 with RSA) and the X.509 certificate;
  - **ID `0x01000201`**: per-file hashes;
- then the u64 size again, then `RPK Sig Block 42`.

**The outer `.rpk`** has a second block of the same shape before its own central directory. It signs the whole package.

- A self-signed RSA certificate of your own works. Confirmed on a Band 10.
- **Keep the same key forever.** The certificate is the app's identity on the band, and the band may refuse to update an app whose certificate changed.
- **The fingerprint** the band reports in the quick-app list ([spec-watchfaces-apps.md](spec-watchfaces-apps.md) §2.1) is probably a digest of this certificate. Not yet confirmed on hardware.

---

## 3. Building an app

### 3.1 Toolchain

- Xiaomi publishes the tools on npm, under ISC:
  - `aiot-toolkit` (the `aiot` CLI);
  - `@aiot-toolkit/aiotpack` (the packer);
  - `create-aiot` (scaffolding: `npm create aiot`).
- They run on Linux with Node 20 or newer. Docs: <https://iot.mi.com/vela/quickapp/en/tools/toolkit/start.html>.
- **Commands:**
  - `aiot start`: dev server and emulator;
  - `aiot build`: debug `.rpk`;
  - `aiot release`: minified release `.rpk`, signed with your own key.
- **Project layout:**

  ```
  package.json            devDependency aiot-toolkit; scripts build/release
  sign/                   private.pem + certificate.pem (never in git)
  src/manifest.json       §2.3 fields
  src/app.ux              app-level script/style; keeps the /**manifest**/ marker
  src/pages/<name>/<name>.ux   one page = <template> (single root) + <style> + <script>
  src/common/             images, shared JS
  src/i18n/               optional string tables
  ```

  Output lands in `dist/`, named `<package>.<debug|release>.<version>.rpk`.
- **Signing key:**
  - `aiot build` takes the first of `sign/debug/{private,certificate}.pem`, `sign/{private,certificate}.pem`, then the toolkit's built-in development key;
  - `aiot release` takes `sign/release/…`, then `sign/…`, and stops if neither exists;
  - make an RSA key pair and a self-signed X.509 certificate in PEM, for example with `openssl req -x509 -newkey rsa:4096 …`;
  - in CI, keep the key in a repository secret.
- **Screen:** the Band 10 is a 212 × 520 capsule screen, 326 PPI. The Band 9 is 192 × 490. OpenMemeBand's apps use `designWidth: 212`.
- **px scaling:** the framework multiplies every px length by the screen's width / `designWidth` (Vela docs, multi-screen adaptation). Widths and heights scale by the same factor, so:
  - with `designWidth: 212`, a Band 9 draws everything at 192 / 212 of its size, and its screen is 490 × 212 / 192 ≈ 541 layout px high, not 520: a taller capsule;
  - a page that only uses the Band 10's 520 px leaves about 20 px unused at the bottom of a Band 9;
  - something that has to stay sharp, such as a QR module, should be a whole number of layout px; on a Band 9 one layout px is about 0.906 screen pixels.
- **Other screens:** to use the full height, read the size at run time with `@system.device` `getInfo` (`screenWidth`, `screenHeight`), as `bandapp/shared/screen.js` does. Round and square screens need their own layout (`@media (shape: …)` or a page per shape).
- **Not yet confirmed on hardware:** the scaling rule above comes from Xiaomi's docs. `getInfo`, the taller-page layout and the 128 px icon have not run on a band yet; the Band 10 layout at `designWidth: 212` is the one confirmed. See [bandapp/README.md](../../bandapp/README.md#screen-sizes).
- **Installing:** upload type 64, see [spec-watchfaces-apps.md](spec-watchfaces-apps.md) §2.3.

### 3.2 What apps can do on a Band 10

Confirmed on a Band 10 (firmware 3.2.7):
- `system.fetch` is not available. `system.interconnect` (type 20/8 and 20/9 on the wire) is the only way to get data from the phone.
- `@system.brightness` `setValue` and `setKeepScreenOn` work. **`getMode` and `setMode` hang the band until it restarts.** Never call them.
- Bundled PNGs must be truecolour with an alpha channel (RGBA). The band draws a palette PNG's transparent pixels black.
- The band seems to cache an image by its path, even across a reinstall. When a bundled image changes, give it a new path.
- Showing an image from a `data:` URI froze the band.
- Messages an app sends in its first moments after opening are often lost.
- Keep memory use light: lay out on demand, and don't do background work while drawing.

Apps stop in the background unless they declare audio, request or geolocation background features.

More notes on OpenMemeBand's own apps are in [bandapp/README.md](../../bandapp/README.md).

---

## 4. Open questions

1. What exactly is the RPK fingerprint (§2.4)?
2. Does the band accept an app signed only with the toolkit's built-in development key?
3. What do the widget bytes after +0x0B, and main-header bytes 0x04 and 0x16, mean?
4. Is the compressed image flag 8 ever used on a Band 10?
