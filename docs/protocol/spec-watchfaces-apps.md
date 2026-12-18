# Watch faces (type 4) and quick apps / RPK (type 20)

How the phone lists, switches, installs and removes watch faces and quick apps (`.rpk`) on the band, and how it uploads the files. The file formats themselves are in [spec-face-rpk-formats.md](spec-face-rpk-formats.md).

**Confirmed on a Band 10:**
- the face list (4/0), set current (4/1) and install from a file (4/4, then a type 16 upload);
- prepare status 2 ("already installed");
- the quick-app list (20/0), install (20/1, then a type 64 upload), launch (20/4), the status handshake (20/6, 20/7) and messages both ways (20/8, 20/9).

Everything else is marked **Not yet confirmed on hardware**.

Notation is the same as in [spec-notifications-calls-find.md](spec-notifications-calls-find.md):
- `T/S` means `Command.type = T`, `Command.subtype = S`.
- P→B means phone to band, and B→P means band to phone.
- `X.n` is field `n` of message `X`.
- All messages are proto2. Protobuf commands go on channel 1, encrypted. Upload parts go on channel 2, in plaintext (see [transport.md](transport.md)).

Proto types: `u32` = uint32 varint, `u64` = uint64 varint, `i32` = int32 varint (negative values take 10 bytes), `str` = string, `bytes`, `bool`, `msg` = embedded message. Fields marked **req** should always be sent, even when they are zero or empty.

## 0. Command fields used here

| Command field | Message | Type |
|---|---|---|
| 6 | `Watchface` | 4 |
| 22 | `Rpk` | 20 |
| 24 | `DataUpload` | 22 |

Allow **8 s** for the reply to any request in this file, unless a step says otherwise.

---

## 1. Watch faces: type 4, `Command.6` (Watchface)

### 1.1 `Watchface` message

A oneof: exactly one of these fields is set.

| # | Name | Type | Used in |
|---|---|---|---|
| 1 | list | msg `WatchfaceList` | 4/0 reply |
| 2 | faceId | str | 4/1, 4/2 and 4/14 requests |
| 3 | path | str | A file path. Not used by OpenMemeBand |
| 4 | ok | bool | 4/1 and 4/2 replies. On the wire it is a varint 1 |
| 5 | prepareStatus | i32 | 4/4 reply, short form (see §1.5) |
| 6 | installStart | msg `FaceInstallStart` | 4/4 request |
| 7 | installResult | msg `FaceInstallResult` | 4/5 (B→P) |
| 8 | removeList | msg `{1: repeated msg {1: str faceId}}` | 4/6 batch delete. Not yet confirmed on hardware |
| 9 | prepareReply | msg `FacePrepareReply` | 4/4 reply, long form. Not yet confirmed on hardware |
| 10 | face | msg `FaceInfo` | 4/7 and 4/14 replies: one face. Not yet confirmed on hardware |
| 11 | dataList | msg `{1: repeated i32}` | 4/10 reply (complication data types) |
| 12 | edit | msg `EditRequest` | 4/11 request: change a face's style, colour or slot widgets (§1.10). Not yet confirmed on hardware |
| 13 | editReply | msg `EditResponse` | 4/11 reply (§1.10). Not yet confirmed on hardware |
| 14 | imageResult | msg `{1: i32 code, 2: str id, 3: str backgroundImage}` | 4/12. Not covered here |
| 15 | fontResult | msg `{1: u32 code, 2: str id}` (id = the font's md5) | 4/13. Not covered here |
| 16 | listRequest | msg `{1: u32 startIndex req}` | 4/0 request for a later page (§1.3). Not yet confirmed on hardware |
| 17 | faceEvent | msg `{1: u32 type req, 2: str id req, 3: str nextCurrentId}` | 4/15 (§1.8). Not yet confirmed on hardware |

### 1.2 Subtypes

| Sub | Name | Dir | Body |
|---|---|---|---|
| 0 | LIST | P→B empty; B→P reply | reply: `Watchface.1` |
| 1 | SET_CURRENT | P→B; B→P reply | request `Watchface.2 = id`; reply `Watchface.4 = ok` |
| 2 | DELETE | P→B; B→P reply | request `Watchface.2 = id`; reply `Watchface.4 = ok` |
| 4 | PREPARE_INSTALL | P→B; B→P reply | request `Watchface.6`; reply `Watchface.5` or `Watchface.9` |
| 5 | INSTALL_RESULT | B→P, unsolicited, after the upload | `Watchface.7`. Not yet confirmed on hardware |
| 6 | DELETE_MANY | P→B | `Watchface.8`. Not yet confirmed on hardware |
| 3 | REMOVE_PHOTO | P→B | Removes a photo from a photo face. Not covered here |
| 7 | GET_CURRENT | P→B; B→P reply | request: type and subtype only, no `Command.6`; reply `Watchface.10` = the current face (§1.8). Not yet confirmed on hardware |
| 10 | DATA_LIST | P→B; B→P reply | reply `Watchface.11` |
| 11 | EDIT | P→B; B→P reply | request `Watchface.12`; reply `Watchface.13` (§1.10). Not yet confirmed on hardware |
| 12 | IMAGE_RESULT | B→P, after a background-image upload (type 48) | `Watchface.14`. Not covered here |
| 13 | FONT_RESULT | B→P, after a face font upload (type 53) | `Watchface.15`. Not covered here |
| 14 | GET_ONE | P→B; B→P reply | request `Watchface.2 = id`; reply `Watchface.10` (§1.8). Not yet confirmed on hardware |
| 15 | FACE_EVENT | B→P, unsolicited | `Watchface.17`: a face was switched, deleted or changed on the band (§1.8). Not yet confirmed on hardware |

Subtypes 3, 12 and 13 are not used by OpenMemeBand.

### 1.3 `WatchfaceList` (4/0 reply) and `FaceInfo`

`WatchfaceList`: field 1 is a repeated `FaceInfo`; field 2 (u32 `nextIndex`) is where the next page starts.

**Paging.** A band may send its list in pages. While `WatchfaceList.2` is non-zero, send 4/0 again with `Watchface{16: {1: nextIndex}}` and join the pages; 0 or absent means that was the last page. The Band 10 has always sent its whole list at once, so paging is not yet confirmed on hardware. OpenMemeBand sends the first 4/0 with an empty body, as before, reads at most 20 pages, and stops if the next index doesn't move forward.

| # | Name | Type | Notes |
|---|---|---|---|
| 1 | id | str **req** | Decimal digits as text, often 9 digits |
| 2 | name | str **req** | Already localised by the band |
| 3 | isCurrent | bool **req** | The active face |
| 4 | canRemove | bool | False for faces built into the firmware |
| 5 | versionCode | u64 | A store version. Often 0 |
| 6 | canEdit | bool | |
| 7 | backgroundColor | str | A colour string |
| 8 | backgroundImage | str | An MD5 string, not an image (see [face-previews.md](face-previews.md) §2) |
| 9 | style | str | |
| 10 | dataList | repeated i32 | Complication data types the face supports |
| 11 | supportImageFormat | i32 | Photo faces |
| 12 | backgroundImageList | repeated str | MD5 strings |
| 13 | slotItems | repeated msg `{1: str slotId req, 2: str widgetId req, 3: u32 posIndex}` | The widget in each editable slot (§1.10) |
| 14 | foregroundColor | bytes | |
| 15 | styleColorIndex | u32 | |
| 16 | supportImageGroup | bool | Photo-album face |
| 17 | imageGroup | msg | Photo list (`{md5, size}` pairs) and max count (default 8) |
| 18 | onTrial | bool | Paid face in trial mode |
| 19 | literalItems | msg | Custom text on the face |
| 20 | supportVideoFormat | i32 | Video faces |
| 21 | themeColor | u32 | |
| 22 | themeColorList | repeated u32 | |

Fields 19–22 are not yet confirmed on hardware.

A client needs only fields 1–4 to list, switch and delete faces. Fields 5 onward are for editing faces and are optional.

### 1.4 Set current and delete

- **Set (4/1).** Send `Watchface{2: id}`. The reply is 4/1 with `Watchface{4: true}` on success. Treat a missing field 4, or `false`, as a failure. Confirmed on a Band 10.
- **Delete (4/2).** Send `Watchface{2: id}`. The reply is 4/2 with `Watchface{4: bool}`. Then ask for the list again.
  - Don't send a delete for a face that is built in (`canRemove` false), unknown, or current. What the band does if you try is not known, so keep these checks on the phone.
- **Delete many (4/6).** Sends a list of IDs. Not yet confirmed on hardware, and not needed.

### 1.5 Install flow

| Step | Dir | Command | Payload / rule |
|---|---|---|---|
| 1 | P→B | 4/4 | `Watchface{6: FaceInstallStart}` (below) |
| 2 | B→P | 4/4 | Either `Watchface{5: status}` (short form) or `Watchface{9: FacePrepareReply}` (long form). 0 means go ahead. Other codes are in §1.6. Which form the Band 10 uses is not yet confirmed; handle both |
| 3 | P→B | 22/0 | Upload request with type **16**, the md5 of the `.bin` and its size (§3) |
| 4 | B→P | 22/0 | Upload ack: errno, resume offset, chunk size (§3) |
| 5 | P→B | channel 2 | Upload parts (§3) |
| 6 | B→P | 4/5 | `Watchface{7: FaceInstallResult}`, after the last part. It can take up to about **80 s**. A different face ID, or a code other than 2 or 3, means failure. Not yet confirmed on hardware |
| 7 | P→B | 4/1 | If the code was 2, or no result came, set the new face as current. Code 3 probably means "installed and already applied" (not yet confirmed); then skip the set |
| 8 | P→B | 4/0 | Refresh the list. The new ID being in the list is the final check |

**`FaceInstallStart`** (`Watchface.6`, P→B)

| # | Name | Type | Notes |
|---|---|---|---|
| 1 | id | str | Face ID, digits. Must match the ID inside the file |
| 2 | size | u32 | Size of the `.bin` in bytes |
| 3 | versionCode | u64 | Store version. 0, or left out, when unknown |
| 4 | compressMode | u32 | Compression modes the phone supports. Leave it out (no compression) |
| 5 | license | msg `{1: str license, 2: str sign, 3: u32 trialSeconds}` | Paid or trial store faces only. A self-built face installs on a Band 10 without it |

**`FacePrepareReply`** (`Watchface.9`, B→P). Not yet confirmed on hardware.

| # | Name | Type | Notes |
|---|---|---|---|
| 1 | id | str | |
| 2 | code | i32 **req** | 0 = go ahead, otherwise §1.6 |
| 3 | compressMode | u32 | The compression mode the band picked. 0 or absent when nothing was offered |
| 4 | sliceLength | u32 | Part size for a band that doesn't support the 22/0 handshake. Otherwise the chunk size comes from the 22/0 ack |
| 5 | canReplace | bool | Set with a non-zero code when storage is full but the band can replace the current face. If the user agrees, start the upload anyway; no further message is needed |

**`FaceInstallResult`** (`Watchface.7`, B→P)

| # | Name | Type | Notes |
|---|---|---|---|
| 1 | id | str **req** | Must match the face being installed |
| 2 | code | i32 **req** | 2 or 3 = installed (see step 7); anything else = failed |
| 3 | supportEdit | bool | The face can be edited. 0 when seen |
| 4 | supportImageFormat | i32 | Pixel format for photos. 0 when seen |
| 5 | supportMaxImageCount | u32 | Most photos the face takes |
| 6 | supportImageGroup | bool | Photo-album face |
| 7 | supportVideoFormat | i32 | Video faces. Not yet confirmed on hardware |

### 1.6 Prepare-install status codes (4/4 reply)

The code is in `Watchface.5`, or in `Watchface.9.2`.

| Code | Meaning | Status |
|---|---|---|
| 0 | Accepted; start the upload | Confirmed on a Band 10 |
| 1 | Band busy; try again later | Not yet confirmed on hardware |
| 2 | Already installed. The band keeps its copy; sending 4/1 then makes it current. The file is **not** replaced | Confirmed on a Band 10 |
| 3 | Not enough storage | Not yet confirmed on hardware |
| 4 | Battery too low | Not yet confirmed on hardware |
| 5 | Downgrade: the band has a newer version | Not yet confirmed on hardware |
| 6 | Not supported | Not yet confirmed on hardware |
| 7 | Too many faces | Not yet confirmed on hardware |
| 8 | Network error | Not yet confirmed on hardware |
| 9 | Band too hot | Not yet confirmed on hardware |
| 10 | Band too cold | Not yet confirmed on hardware |
| 255 | Failed | Not yet confirmed on hardware |
| other | Failure. Show the code | |

The same codes answer a quick-app install (20/1, `Rpk.3.1`) and an upload request (22/0).

When `Watchface.9.5` (`canReplace`) is true with a non-zero code, the band is full but can replace the current face. OpenMemeBand then tells the user that deleting one face should make enough room.

The same codes can also come back as the 4/5 result code after a failed upload. On that path, 2 and 3 mean success, so in practice only 1 and 4 show up as failures there.

Because of code 2, a rebuilt face needs a **new ID** to replace an older build on the band. See [spec-face-rpk-formats.md](spec-face-rpk-formats.md) §1.7.

### 1.7 The face file (`.bin` / `.face`)

The full layout is in [spec-face-rpk-formats.md](spec-face-rpk-formats.md) §1. In short, Band 10 faces use the `5A A5` family (magic `5A A5 34 12`). Confirmed on a Band 10.

All integers are little-endian.

| Offset | Size | Content |
|---|---|---|
| 0x00 | 2 | Magic `5A A5` (Band 10 files continue with `34 12`) |
| 0x20 | u32 | Offset of the preview image block (0 means none) |
| 0x28 | NUL-terminated ASCII | **Face ID**, all decimal digits |
| 0x68 | NUL-terminated UTF-8 | Face name. If the 4 bytes here are `FF FF FF FF`, the name is localised instead (next two rows) |
| 0x74 | u32 | Localised-name table offset |
| 0x78 | u32 | Localised-name table size (only used if size > 8) |

- **Localised-name table.** No Band 10 face seen so far uses it, but `5A A5` files for other bands may. The layout:
  - a u64 locale bitmap;
  - then one u32 length for each set bit, lowest bit first;
  - then the UTF-8 strings back to back, in the same order.
- Bit order of the locales:
  - bits 0–9: en_US, zh_CN, zh_TW, ja_JP, es_ES, fr_FR, de_DE, ru_RU, pt_BR, pt_PT;
  - bits 10–19: it_IT, ko_KR, tr_TR, nl_NL, th_TH, sv_SE, da_DK, vi_VN, nb_NO, pl_PL;
  - bits 20–30: fi_FI, in_ID, el_GR, ro_RO, cs_CZ, uk_UA, hu_HU, sk_SK, ar_EG, iw_IL, zh_HK.
- **Preview block** (at the offset from 0x20): u8 pixel format, u8 flags, 2 bytes, u16 width, u16 height, u32 data size, then the data. See [face-previews.md](face-previews.md) §1.

**Another format, "v3"** (magic `00 00 06 07 00 02 00 01`, at least 100 bytes), exists for other devices. It has a u8 name length at offset 20, the UTF-8 name at 21, and a u32 LE preview offset at 89. It has no face ID at a known offset, so OpenMemeBand doesn't install it. No Band 10 face uses it.

**Checks before installing:**
1. The magic is `5A A5`.
2. The face ID is all digits.
3. The name exists.
4. Optionally, the preview's aspect ratio matches the screen, **212 × 520** (about 0.41). This is a weak check: the Band 9's 192 × 490 has nearly the same ratio.

**Size limits:**
- The band refuses through codes 3, 7 or `canReplace`.
- The upload format caps a file at 65 535 parts × (chunk size − 4) bytes, about 256 MiB at a 4096-byte chunk.
- OpenMemeBand caps uploads at 32 MiB. Real Band 10 faces are a few hundred KB to a few MB.
- The band's free storage can be read with 2/62 (§1.9).

### 1.8 Live face sync: get current (4/7), get one (4/14), face events (4/15)

The user can switch or delete faces on the band itself. These three commands keep the phone's list right without reading the whole list each time. All three are **not yet confirmed on hardware**.

**Get current face (4/7).** P→B: `Command{1: 4, 2: 7}`, with no `Command.6`. The band answers 4/7 with `Watchface{10: FaceInfo}` (§1.3), the current face. A reply with no field 10, or none within 8 s, means the band doesn't do it: keep the list as it is.

**Get one face (4/14).** P→B: `Watchface{2: id}`. The band answers 4/14 with `Watchface{10: FaceInfo}` for that face.

**Face events (4/15, B→P, unsolicited).** `Watchface.17`, no reply expected:

| # | Name | Type | Notes |
|---|---|---|---|
| 1 | type | u32 **req** | What happened (below). proto2 leaves out 0 |
| 2 | id | str **req** | The face it is about |
| 3 | nextCurrentId | str | With type 1: the face the band switched to |

| Type | Meaning | What to do |
|---|---|---|
| 0 | `id` became the current face on the band | Mark it current. If it isn't in the list, ask for it with 4/14 and add it |
| 1 | `id` was deleted on the band | Drop it. Mark `nextCurrentId` current (ask with 4/14 if it isn't in the list) |
| 2 | `id` was added or changed on the band | Ask for it with 4/14; replace it in the list or add it |
| other | | Read the whole list again |

**Capability bit.** A band that sends face events sets bit `0x400000` in the **second** capability word (DeviceConfirm field 3, see [spec-band-settings-extra.md](spec-band-settings-extra.md) §8). A client may then skip re-reading the whole list after its own 4/1 and 4/2. Not yet confirmed on hardware. Don't confuse it with bit `0x400000` of the first word (§4).

**What OpenMemeBand does:**
- After the first face list of a connection, it logs whether the face-events bit is set and sends one 4/7. The log says, once per run, whether the band answered 4/7, 4/14 and whether it sent any 4/15.
- On a face event it updates the list in place. Whatever it can't place (an unknown face that 4/14 doesn't return, an empty ID, an unknown type) makes it read the whole list again (4/0).
- When the faces page opens: with the face-events bit, one 4/7 to check the current face; without it, the whole list again, which also shows faces switched or deleted on the band. Nothing is polled.
- After two unanswered 4/7 requests on one connection it stops sending 4/7 until the next connection.

### 1.9 Storage left (2/62)

Free space for faces and apps. Type 2 (System), `Command.4`. Not yet confirmed on hardware.

- **Request.** P→B: `Command{1: 2, 2: 62}`, no body.
- **Reply.** 2/62 with `System{44: StorageInfo}`:

| # | Name | Type | Notes |
|---|---|---|---|
| 1 | used | u64 **req** | Bytes in use. proto2 may leave out 0 |
| 2 | total | u64 **req** | Bytes in all |

Free = total − used. Ignore a reply with no total, or with more used than total.

The band drops a second System request that comes right after another, so send 2/62 on its own, after the setting reads sent at connect.

**What OpenMemeBand does:**
- Reads it when the faces page opens with the band connected, and again after an install or delete, but only if the band answered before on that connection. Never in a loop. After two unanswered reads, or a reply without field 44, it stops asking until the next connection.
- Shows "X free of Y on the band" under the install buttons. Without an answer the line stays hidden.
- Before installing a picked file larger than the free space, it shows the same advice as for prepare code 3 (§1.6), with both sizes, and lets the user install anyway: the band's own answer to 4/4 or 20/1 has the last word. Whether the figures really are bytes, and whether they count the space faces and apps can use, is not yet confirmed.

### 1.10 Editing a face (4/11)

Changes a face that is already on the band, without installing it again: its style, its style colour, or the widget in one of its editable slots. This is the same kind of change the band's own editor makes (press and hold the face). **Nothing in this section is confirmed on hardware yet.**

**Request.** P→B: `Watchface{12: EditRequest}`.

| # | Name | Type | Notes |
|---|---|---|---|
| 1 | id | str **req** | The face |
| 2 | setCurrent | bool **req** | Make the face current as well. Always present (proto2 required) |
| 3 | backgroundColor | str | Older editors. Not used |
| 4 | backgroundImage | str | MD5 of a photo sent with a type-48 upload. Not used |
| 5 | backgroundImageSize | u32 | Not used |
| 6 | style | str | The style's name, as in `FaceInfo.9` |
| 7 | dataList | repeated i32 | Older complication data types. Not used |
| 8 | backgroundImageList | repeated str | Photo faces. Not used |
| 9 | backgroundImageSizeList | repeated u32 | Photo faces. Not used |
| 10 | orderImageList | repeated str | Photo order. Not used |
| 11 | deleteAllImages | bool | Photo faces. Not used |
| 12 | slotItemList | repeated msg `{1: str slotId req, 2: str widgetId req, 3: u32 posIndex}` | The widget for each slot |
| 13 | foregroundColor | bytes | `FF r g b`. Not used |
| 14 | styleColorIndex | u32 | The style colour |
| 15 | imageGroupList | msg | Photo-album faces. Not used |
| 16 | literal | msg | Custom text on the face (with a font sent as a type-53 upload). Not used |
| 17 | themeColor | u32 | Newer firmware. Not used |
| 18 | themeColorList | repeated | Newer firmware. Not used |

**Reply.** 4/11 with `Watchface{13: EditResponse}`:

| # | Name | Type | Notes |
|---|---|---|---|
| 1 | id | str **req** | The face |
| 2 | code | i32 **req** | Below |
| 3 | canAcceptImageCount | u32 | Photo faces |
| 4 | expectedSliceLength | u32 | Photo faces: the part size for the upload that follows |

| Code | Meaning |
|---|---|
| 0 | Success |
| 1 | Success, but storage is low |
| 2 | Failed: not enough storage |
| 3 | Failed: invalid parameter |
| 4 | Failed |

After a change the band is expected to send a face event of type 2 (§1.8) for the face.

**Where the values come from.** `FaceInfo` (§1.3) has the face's current `style` (9), `slotItems` (13) and `styleColorIndex` (15), and `canEdit` (6). It does **not** list the other styles, colours or widgets a face has; those are in the face file:
- **Styles** are the face file's normal records in a multi-style layout ([spec-face-rpk-formats.md](spec-face-rpk-formats.md) §1.3). Each record's 0x48-byte name block starts with the style name (UTF-8, up to 0x44 bytes). The u32 at block +0x44 has bit 0 set for an AOD record; the rest of it is the byte length of a u32 list that follows the block (the style's colour indices). So a record is 0x58 + 0x48 + that length bytes long.
- **Style colours.** Main header 0x18 is the number of u32 colours (`0x00RRGGBB`) in a table right after the main header. A style's colour list holds indices into that table.
- **Slots** are a record's type-8 definitions whose record has mode 0: `u8 count, 0, u8 mode, 0`, then `count` × u32 references to type-9 options (`u24 index | u8 type`). Each option's name is 36 bytes of UTF-8, or `FF FF FF FF` plus a reference to a type-6 localised string. A slot ID is `0x08000000 | index` and a widget ID is the option's reference (`0x09000000 | index`), both written as unsigned decimal text. Each style has its own slots.

**What OpenMemeBand does:**
- Reads the face file's styles, colours and slots when a face is installed through the app, or when the user picks the face's file in the editor (it isn't installed again). Without the file, nothing is offered.
- Offers a change only where the band's report and the file agree: the band's current style must be one of the file's style names, and every slot and current widget the band reports must be in the current style's slots. Colours are offered only when the style's colour list is 0, 1, 2… (so a list position and a table index are the same number) and the band reported a colour. Anything else is left out, and the log says why.
- One change per request, sent only when the user taps Send: `{1: id, 2: true}` plus **one** of field 6, field 12 or field 14. Field 12 always carries every slot the band reported, in its order and with its `posIndex`, with one widget changed. Nothing else is sent.
- `setCurrent` is always true. Mi Fitness sends it that way, and for the current face it changes nothing. What the band does with false is not known, so it is avoided.
- Before sending it reads the face again (4/14, or the list when 4/14 gets no answer) and checks the change against that. It waits 10 s for the reply, then reads the face once more and reports what changed. The request, the reply code and the face before and after go to the log.
- The first time, the editor explains that this is experimental and asks the user to try one change on one face.

---

## 2. Quick apps (RPK): type 20, `Command.22` (Rpk)

### 2.1 `Rpk` message

| # | Name | Type | Used in |
|---|---|---|---|
| 1 | list | msg `{1: repeated RpkApp}` | 20/0 reply |
| 2 | installStart | msg `RpkInstallStart` | 20/1 request |
| 3 | installReply | msg `{1: i32 status req, 2: u32 sliceLength}` | 20/1 reply. Field 1 is the status (§1.6 codes). Field 2 is a part size, like `FacePrepareReply.4` |
| 4 | installResult | msg `{1: i32 code req, 2: str package, 3: RpkApp}` | 20/2 after an install. Code 0 = installed, 1 = failed, 2 = the band couldn't verify the app's signature. Not yet confirmed on hardware |
| 5 | app | msg `RpkRef` | 20/3 uninstall request; 20/6 status request |
| 6 | launch | msg `{1: RpkRef app, 2: str targetPackage}` | 20/4 |
| 7 | permissions | msg `{1: repeated {1: RpkRef, 2: repeated i32}}` | App permissions. Not covered here |
| 8 | phoneAppStatus | msg `{1: RpkRef, 2: i32 status}` | 20/7. Status 1 = phone side connected, 2 = disconnected, 3 = not installed on the phone |
| 9 | message | msg `{1: RpkRef, 2: bytes payload}` | 20/8 (P→B), 20/9 (B→P) |
| 10 | | msg | 20/10, sent by the band with an empty body. Meaning unknown |
| 11–19 | | | Licences and other features. Not covered here |

**`RpkApp`** (list entry)

| # | Name | Type | Notes |
|---|---|---|---|
| 1 | package | str | e.g. `com.example.app` |
| 2 | fingerprint | bytes | Needed to uninstall, launch or message the app |
| 3 | versionCode | u32 | |
| 4 | canRemove | bool | False for apps that ship with the firmware |
| 5 | name | str | Display name |

**`RpkRef`**: `{1: str package, 2: bytes fingerprint}`.

**`RpkInstallStart`**: `{1: str package, 2: u32 versionCode, 3: u32 size}`. Fill field 2 from the manifest's `versionCode`.

### 2.2 Subtypes

| Sub | Name | Dir | Body | Status |
|---|---|---|---|---|
| 0 | LIST | P→B empty; B→P reply | reply `Rpk.1` | Confirmed on a Band 10 |
| 1 | INSTALL_PREPARE | P→B; B→P reply | request `Rpk.2`; reply `Rpk.3` | Confirmed on a Band 10 |
| 2 | INSTALLED | B→P, after the upload | `Rpk.4` with the result code | Not yet confirmed on hardware |
| 3 | UNINSTALL | P→B; sometimes B→P | `Rpk.5`. The band often sends no reply, so ask for the list straight away | Not yet confirmed on hardware |
| 4 | LAUNCH | P→B | `Rpk.6`. The app's own package name works as the target | Confirmed on a Band 10 |
| 6 | APP_STATUS_REQUEST | B→P | `Rpk.5` = the app that started. It asks whether its phone side is there. Sent whenever the app opens, including when it is opened on the band | Confirmed on a Band 10 |
| 7 | PHONE_APP_STATUS | P→B | `Rpk.8`, the answer to 20/6 (echo its package and fingerprint). Until status 1 arrives, the app's interconnect stays disconnected: `send` fails with 1006 "not connected" | Confirmed on a Band 10 |
| 8 | MESSAGE to band app | P→B | `Rpk.9` | Confirmed on a Band 10 |
| 9 | MESSAGE from band app | B→P | `Rpk.9` | Confirmed on a Band 10 |
| 10 | (unknown) | B→P | Empty `Rpk.10`. Needs no answer | Not yet confirmed on hardware |
| 11 | (licence push) | P→B | `Rpk.11` | Not covered here |

### 2.3 Flows

**List**
1. Send 20/0 with an empty body.
2. The band replies 20/0 with `Rpk{1: {1: [RpkApp…]}}`.

Keep the fingerprint for each package: uninstall, launch and messages need it.

**Install**

| Step | Dir | Command | Payload / rule |
|---|---|---|---|
| 1 | P→B | 20/1 | `Rpk{2: {1: package, 2: versionCode, 3: size}}` |
| 2 | B→P | 20/1 | `Rpk{3: {1: status}}`. 0 = go ahead. Any other value: stop and show its meaning from §1.6 |
| 3 | P→B | 22/0 | Upload request with type **64**, the md5 of the `.rpk` and its size (§3) |
| 4 | B→P | 22/0 | Upload ack |
| 5 | P→B | channel 2 | Upload parts |
| 6 | B→P | 20/2 | `Rpk{4: {1: code, 2: package}}`. Wait up to **120 s**. Code 0 = installed, 1 = failed, 2 = signature check failed (the likeliest failure for an app signed by its author). Not yet confirmed on hardware |
| 7 | P→B | 20/0 | Refresh the list and check the package is now in it |

**Uninstall**
1. Send 20/3 with `Rpk{5: {1: package, 2: fingerprint}}`. The fingerprint comes from the list.
2. Expect no reply, or a 20/3 reply.
3. Then send 20/0 and check the package is gone.

Don't offer uninstall when `canRemove` is false.

**Launch and messages.** Confirmed on a Band 10.
1. Optional: send 20/4 with `Rpk{6: {1: {package, fingerprint}, 2: package}}` to open the app.
2. Whenever the app starts (from the phone or by the user), the band sends 20/6 with `Rpk{5: ref}`, asking whether the phone side is there.
3. Answer 20/7 `Rpk{8: {1: ref, 2: 1}}`, echoing the ref. This is what connects the app's `system.interconnect`. The phone may also send it unprompted after each connect.
4. Then 20/8 (phone → app) and 20/9 (app → phone), both `Rpk{9: {1: ref, 2: bytes}}`, with no acks. The payload is opaque bytes; OpenMemeBand's apps use UTF-8 JSON. On the band, `onmessage` gets `{data: "<the text>"}`.
5. Send 20/7 with status 2 when the phone side goes away.

The band drops messages an app sends in its first moments after opening. See [bandapp/README.md](../../bandapp/README.md) for how OpenMemeBand's apps handle this.

### 2.4 The `.rpk` file

An `.rpk` is a zip archive. Its root has `manifest.json` with:
- `package` (required): the app ID used everywhere above;
- `name` (required): the display name;
- `versionName`;
- `versionCode` (int, defaults to 1).

Full details, including the signature, are in [spec-face-rpk-formats.md](spec-face-rpk-formats.md) §2.

- The **fingerprint** is not in the manifest. It probably comes from the app's signing certificate. Read it back from the band's list.
- No phone-side size limit is known. OpenMemeBand's 32 MiB cap applies.

---

## 3. The 22/0 upload for large files

The handshake and the part format are the same as for notification icons ([spec-notifications-calls-find.md](spec-notifications-calls-find.md) §1.4):
- request `DataUpload{1: {1: type, 2: md5, 3: size}}`;
- ack `DataUpload{2: {1: md5, 2: errno, 4: resume offset, 5: chunk size}}`;
- one blob `00 | type | md5[16] | length u32 LE | data | crc32 LE`, cut into parts, each with a header of `partCount u16 LE | partIndex u16 LE (1-based)`.

Only the type differs. The type byte is `kind × 16 + subkind`:

| Kind | Type byte |
|---|---|
| Watch face | 16 (1·16 + 0) |
| Firmware | 32 (2·16 + 0) |
| Silent firmware update | 47 (2·16 + 15) |
| Photo / face background image | 48 (3·16 + 0) |
| Notification icon | 50 (3·16 + 2) |
| Card cover | 51 (3·16 + 3) |
| Face font (TTF), answered by 4/13 | 53 (3·16 + 5) |
| Music cover | 56 (3·16 + 8) |
| Quick app | 64 (4·16 + 0) |

Types 16 and 64 are confirmed on a Band 10. OpenMemeBand uses only 16, 50 and 64; 47, 48, 51, 53 and 56 are not yet confirmed on hardware.

Rules for large files:

| Topic | Rule |
|---|---|
| Ack field 3 (u32) | The compression mode the band picked. Ignore it |
| Chunk size | Ack field 5, including the 4-byte part header. When it is missing, use **4096**. The Band 10's value is not yet confirmed: log it |
| Request field 4 (u32) | Compression modes the phone supports. Optional; leave it out |
| Bands without the 22/0 handshake | Send the parts at `FacePrepareReply.4`, or 4096. The Band 10 supports the handshake, so treat a "not supported" answer as an error |
| Resume (ack field 4 > 0) | Field 4 is how many bytes of this file (same md5) the band already has. Send only `data[resume..]`: the blob's length field is then **size − resume**, the CRC covers the header + the remaining data, the md5 stays that of the whole file, and the part numbers start again from 1. Not yet confirmed on hardware (see below) |
| Rounds (files over 10 MiB) | The remaining data goes in rounds of 10 MiB (10 485 760 bytes). The header goes only at the start of the first round and the CRC only at the end of the last. Each round is cut into parts of its own, so a round's last part can be short; part numbers run on across rounds, and every part carries the part count of all rounds together. There is no handshake between rounds. A file that fits one round is the same as no rounds. Not yet confirmed on hardware |
| Part numbering | 1..N across the whole blob. The header goes in the first part and the CRC in the last |
| Flow control | The band acknowledges each part at the transport level. Send with a small window (a few frames in flight). Fail if **40 s** pass between two part ACKs |
| Progress | Parts acknowledged out of the total. Show 100 % only when the type-specific result arrives (4/5 or 20/2) |
| Completion | There is none at the type-22 level: the upload ends when the last part is acknowledged. The type-specific message (4/5 for faces, 20/2 for apps) reports success |
| Ack timeout | 8 s for the 22/0 ack |
| Disconnect | The upload fails. Tell the user and let them retry. A retry repeats the whole flow (the type's prepare, then 22/0); a band that kept the start of the file answers with a resume offset (not yet confirmed on hardware) |

**Upload control, 22/1.** Not yet confirmed on hardware. `DataUpload.3` is `{1: i32 control, 2: u32 type, 3: bytes md5}`: the type byte and md5 of the upload it is about.
- B→P: control **3** means the band cancelled the transfer. Stop sending at once and report "the band cancelled".
- P→B: control 1 pauses and control 2 cancels. A client doesn't need to send these.

Run only one upload at a time. If the band asks for a notification icon (7/15) during a face or app upload, defer or skip it.

**Resume and rounds in OpenMemeBand.** Both are behind an experimental setting, **Resumable uploads** (Settings → Diagnostics & developer), off by default. Off, an upload the band wants to resume is refused (faces and apps) or skipped (icons), and every file goes in one round. **Test resume** on the same page checks a band before the setting is trusted: it reinstalls one of the band apps bundled with OpenMemeBand, sends about half and stops, waits 3 s, then repeats the install flow and expects a resume offset > 0 and no more than what was sent. Whatever the offset, the second go sends the rest, so the app ends up installed.

---

## 4. Band 10 notes

| Topic | Status |
|---|---|
| Transport | Bluetooth Classic SPP (protocol v2). Upload parts go on channel 2 |
| Screen | 212 × 520, pill-shaped |
| Face file format | `5A A5 34 12` with the face ID at 0x28. Confirmed on a Band 10 |
| Prepare reply | Short form (`Watchface.5`) or long form (`Watchface.9`, with a part size and a "can replace" flag). Which one the Band 10 sends is not yet confirmed. Handle both |
| Install result 4/5 | Not yet confirmed on hardware. Wait for it, but don't depend on it: judge by the list (§5) |
| Licence fields in `FaceInstallStart` | Not needed: self-built faces install without them. Confirmed on a Band 10 |
| Capability bits | The login capability word has bit 0x400000 ("faces come as a zip", which changes only how a store packages faces, not the wire) and 0x20000000 ("trial faces"). Not yet confirmed on hardware |
| Chunk size | Not yet confirmed. Log the ack |
| Quick-app signature | The band installs apps signed with a self-made, self-signed certificate. Confirmed on a Band 10 |
| Free storage, max faces | Free storage: 2/62 (§1.9), not yet confirmed on hardware. Max faces: unknown; the band reports it through prepare code 7 |

---

## 5. Recommended minimal implementation

General rules:
- One upload at a time across the app, shared with notification icons.
- Every request has an **8 s** reply timeout.
- Log every unknown field and code.

**Watch face: list**
1. Send 4/0 with an empty body. Wait 8 s for 4/0.
2. Read `Watchface.1.1[]` and keep `{id, name, isCurrent, canRemove}`.
3. If `Watchface.1.2` is non-zero, send 4/0 with `{16: {1: nextIndex}}` and add that page, until the next index is 0 (§1.3). Cap the number of pages.

**Watch face: set current**
1. Send 4/1 `{2: id}`. Wait 8 s for 4/1.
2. `Watchface.4 == true` means OK.
3. Then 4/0 to refresh the list.

**Watch face: delete**
1. Only if the face is in the list, `canRemove` is true and `isCurrent` is false.
2. Send 4/2 `{2: id}`. Wait 8 s for 4/2 `{4: ok}`.
3. Then 4/0.

**Watch face: install**
1. **Parse the file.**
   - Read the magic, ID, name and preview size (§1.7).
   - Refuse a file with no ID (v3), a non-digit ID, or a size of 0 or over 32 MiB.
   - If the ID is all zeros (a placeholder), write a fresh random ID of the same length into the copy you send (see [spec-face-rpk-formats.md](spec-face-rpk-formats.md) §1.7).
   - Compute the md5.
2. **Prepare.**
   - Send 4/4 `{6: {1: id, 2: size}}`. Wait 8 s for 4/4.
   - Read the status from `Watchface.5`, or else from `Watchface.9.2`.
   - **0**: go on.
   - **2**: already installed. Skip to step 6, which makes it current.
   - **Non-zero and `Watchface.9.5 == true`**: ask "Replace the current face?". If yes, go on; if no, stop.
   - **Otherwise**: stop and show the meaning from §1.6.
3. **Handshake.**
   - Send 22/0 `{1: {1: 16, 2: md5, 3: size}}`. Wait 8 s for the 22/0 ack.
   - Stop if errno ≠ 0, or if the ack's md5 is present and different.
   - If resume > 0, send only the rest (§3), or abort when resuming is off.
   - Chunk size: the ack's field 5, or 4096 if it's missing.
4. **Send the parts.**
   - Build them as in §3.
   - Send them on channel 2 with a small in-flight window.
   - Show progress as acknowledged parts out of the total.
   - Abort if 40 s pass with no transport ACK, if the link drops, or if a 22/1 with control 3 arrives.
5. **Wait for the result.**
   - Wait up to **80 s** for 4/5 with `{7: {1: id, 2: code}}`.
   - Code 2 or 3, with a matching ID, means installed.
   - Any other code means failed: map it with §1.6, and use "Couldn't install (code n)" for the rest.
   - **If no 4/5 arrives in time**, don't fail yet: do step 6 and judge by the list.
6. **Make it current.**
   - Unless the code was 3, send 4/1 `{2: id}` and wait 8 s.
   - Then send 4/0 and check the ID is there (and current). That check is the final success or failure.

**RPK: list**
1. Send 20/0 with an empty body. Wait 8 s for 20/0.
2. Read `Rpk.1.1[]` and keep `{package, fingerprint, versionCode, canRemove, name}`.

**RPK: install**
1. **Parse the file.**
   - Open the zip and read `manifest.json` → `package`, `name`, `versionName`, `versionCode` (default 1).
   - Refuse if `package` is missing, or the size is 0 or over 32 MiB.
2. **Prepare.**
   - Send 20/1 `{2: {1: package, 2: versionCode, 3: size}}`. Wait 8 s for 20/1.
   - `Rpk.3.1 == 0` means go on. Anything else: stop, log the code and show its meaning from §1.6.
3. **Handshake.** As for faces, with type **64**.
4. **Send the parts.** As for faces.
5. **Wait for the result.**
   - Wait up to **120 s** for 20/2, then send 20/0.
   - Read `Rpk.4.1`: 1 means failed, 2 means the band rejected the signature. Show that, unless the list plainly shows the new version (the code is not yet confirmed on hardware).
   - Success means the package is in the list, with the new `versionCode` if it had one.
   - If no 20/2 arrives, still send 20/0 and judge by the list.

**RPK: uninstall**
1. Only if the package is in the list and `canRemove` is not false.
2. Send 20/3 `{5: {1: package, 2: fingerprint}}`.
3. Wait up to 3 s for an optional 20/3, then send 20/0.
4. Success means the package is gone.

**RPK: launch** (optional)
1. Send 20/4 `{6: {1: {1: package, 2: fingerprint}, 2: package}}`.
2. Success is a 20/6 for that package within 8 s.

**Errors to show the user.** The §1.6 codes (busy, low battery, no storage, newer version on the band, too many faces, too hot or cold, and so on), already installed, signature rejected (apps), band cancelled, timed out, disconnected, and "this file isn't a Band 10 face/app".

---

## 6. Open questions

1. Does the Band 10 send 4/5 after a face upload, and 20/2 after an RPK upload? With what timing, and what do codes 2 and 3 really mean?
2. Does the Band 10 answer 4/4 with field 5 or field 9? What are its real failure codes?
3. What chunk size does the Band 10 put in the 22/0 ack for large files? Does it keep a stopped upload and ask for a resume offset, and does it accept the remaining-length blob and 10 MiB rounds (§3)?
4. What are the RPK prepare failure codes? Does 20/3 get a reply?
5. What exactly is the RPK fingerprint (a digest of the signing certificate)?
6. What do 22/1 control 3 and 20/10 mean?
7. Does the Band 10 page its face list, send face events (4/15), or answer 4/7 and 4/14? Does it set the face-events bit (second word `0x400000`)?
8. Does the Band 10 answer 2/62, and are the figures bytes of space faces and apps can use?
9. Does the Band 10 accept 4/11 edits? Does `FaceInfo.9` carry the style's name from the face file, and are slot and widget IDs the decimal references described in §1.10? Is `styleColorIndex` a position in the style's colour list or an index into the colour table?
