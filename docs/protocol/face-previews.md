# Watch face previews without a network

Where a picture of a watch face (and of a band app) can come from, when the phone makes no network calls.

## 0. Summary

| Question | Answer |
|---|---|
| Does a face `.bin` carry its own preview? | **Yes.** The u32 at header 0x20 points at an image block. §1 decodes all three kinds |
| Is the compression known? | **Yes.** A simple PackBits-like RLE (§1.3) |
| Colour order? | **B, G, R, A**, straight (not premultiplied) alpha |
| Can the band send a preview of an installed face? | **No.** No message or command carries one (§2) |
| Can the band send an icon for a band app? | **No.** The quick-app list has no icon. The `.rpk` itself has one (its manifest's `icon`) |
| So what can be shown offline? | Previews of faces whose file passes through the phone, and icons of apps whose `.rpk` does. **Built-in faces can't get a real preview** |

## 1. The preview inside a face file

### 1.1 Where it is

- The main header's u32 at **0x20** is the absolute offset of the preview's image block.
- Face header +0x04 holds the same offset for face 0. An AOD face has 0 or `FFFFFFFF` there, so AOD faces have no preview of their own.
- A multi-style face has one preview: the first style.

### 1.2 Image block

All integers are little-endian.

| Offset | Size | Field |
|---|---|---|
| +0 | u8 | Pixel format ("sign"): **0x00** 32-bit, **0x10** palette |
| +1 | u8 | Flags: 0 = stored as is, **4** = compressed. A value of 8 is said to be a second compressed variant; it hasn't been seen in a Band 10 face |
| +2 | 2 | 0 in every preview |
| +4 | u16 | Width |
| +6 | u16 | Height |
| +8 | u32 | Payload length (the bytes on disk) |
| +12 | … | Payload |

### 1.3 The three variants

**Uncompressed 32-bit (sign 0, flags 0).** `width × height` pixels, 4 bytes each, row by row, in the order **B, G, R, A**. The payload length is exactly `w × h × 4`.

**Compressed 32-bit (sign 0, flags 4).** The payload is:

| Offset | Size | Field |
|---|---|---|
| +0 | 4 | Magic `E0 21 A5 5A` |
| +4 | u32 | `rawLength << 4 \| unit`. `unit` is the size of one RLE unit in bytes: **4** here |
| +8 | … | Runs, until `rawLength` bytes are produced |

Each run starts with a control byte `c`:
- **`c & 0x80` set**: a literal run. Copy the next `(c & 0x7F) × unit` bytes as they are.
- **otherwise**: a repeat run. The next `unit` bytes are one value; write it `c` times.

So runs are at most 127 units. The output is the same BGRA pixel stream as the uncompressed form.

**Palette (sign 0x10).** The raw payload (after decompressing, with `unit` = **1**) is:
- a **1024-byte palette**: 256 entries of B, G, R, A;
- then **one index byte per pixel**.

`rawLength` is `1024 + w × h`. A palette preview may be compressed (flags 4) or not. OpenMemeBand accepts a palette shorter than 1024 bytes (any multiple of 4); an index past its end is transparent.

Palette previews are much smaller (a full-size preview drops from about 420 KB to under 60 KB) and the band accepts them. Confirmed on a Band 10.

### 1.4 How the decoding was checked

The decoder was checked against Band 10 faces made by several different tools, including ones in all three variants:
- **RLE.** In every compressed preview, the runs produce exactly `rawLength` bytes and end exactly at the end of the payload. A wrong guess at the run rules would not land on both by chance.
- **Pictures.** Every decoded preview shows a plausible face, with readable digits, a battery figure and so on.
- **Colours.** Read as RGBA, red and yellow elements came out blue. Read as BGRA they are right. So the order is BGRA.
- **Alpha is straight.** Edge pixels exist with alpha 0x08 and a colour channel of 0x1A. Premultiplied colour can't exceed alpha, so this isn't premultiplied. That matches what Android's `Bitmap.createBitmap(int[], …)` expects.
- **Shape.** Many previews have transparent corners that trace the band's pill outline. Others fill the whole rectangle.

`FacePreviewTest` in the protocol module has synthetic cases for each variant, and also checks real face files when they are available on the machine.

### 1.5 What it costs

Decoding a 212 × 520 preview takes one pass over at most about 440 KB. The app stores it as a PNG of roughly 20–150 KB.

## 2. The band can't supply previews

**Not for faces, and not for apps.**

- **Watch face messages (type 4).** In the `Watchface` message and its `FaceInfo` ([spec-watchfaces-apps.md](spec-watchfaces-apps.md) §1.3), the only `bytes` field is `FaceInfo.14 foregroundColor` (and the same colour in the edit message).
  - `FaceInfo.7 backgroundColor` is a colour string.
  - `FaceInfo.8 backgroundImage` and `FaceInfo.12 backgroundImageList` are **MD5 strings** of photos the phone itself uploaded to a photo face. The band never returns the pixels.
  - `FaceInfo.17` (image group) is a list of `{md5, size}` pairs, also references to phone-uploaded photos.
- **Subtypes.** The known type-4 subtypes are 0, 1, 2, 4, 5, 6, 10 and 11. None of them is "get preview".
- **Data upload (type 22).** It has three messages: the upload request (22/0), the band's ack, and an upload control (22/1). All are for phone-to-band uploads. **No band-to-phone file transfer is known**, for faces or anything else.
- **Band apps (type 20).** The list entry is `{1 package, 2 fingerprint, 3 versionCode, 4 canRemove, 5 name}`. No icon.

## 3. Built-in faces

The band holds no picture of its built-in faces that it can send, and their files never pass through the phone. The only other source would be an online catalogue, which OpenMemeBand doesn't use. Shipping pictures of the built-in faces with the app is out: that's Xiaomi's artwork.

## 4. What OpenMemeBand does

| Source | When | Covers |
|---|---|---|
| The `.bin` it installs | After a face install from a file succeeds, or when the band says the face is already installed | Faces installed through the app |
| The `.rpk` it installs | After an app install succeeds | Band apps installed through the app |
| The band apps bundled in the APK | When the Faces & apps screen opens | OpenMemeBand's own apps, however they got onto the band |

- Pictures are PNGs under the app's files dir (`face-previews/<faceId>.png`, `face-previews/apps/<package>.png`). Keys are checked to be digits or a package name before they become file names.
- A face's preview is deleted when the app deletes that face from the band.
- The app icon is the PNG that the `.rpk` manifest's `icon` names (at most 512 KB).
- Every other face shows a plain tile.

## 5. Open questions

1. Is flags 8 (a second compressed variant) ever used on a Band 10? If one turns up, the decoder returns no preview and the plain tile shows.
2. Do faces from Xiaomi's store use the same preview formats? Expected, since the band runs the same binary format, but not yet checked.
