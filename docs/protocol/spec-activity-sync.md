# Activity and health file sync (Band 10)

How the phone gets steps, heart rate, sleep, manual measurements and workouts off the band over the v2 serial transport ([transport.md](transport.md)).

Conventions:

- Everything is little-endian.
- `T/S` is a protobuf Command type/subtype. `Health.N` is field N of the Health body, which is `Command.10`.
- Each fact is marked **Confirmed on a Band 10** or **Not yet confirmed on hardware** where it matters. Unmarked statements describe the format as OpenMemeBand implements it.

The file layouts are in [spec-activity-daily.md](spec-activity-daily.md) (daily activity, daily summary, manual samples) and [spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) (sleep, workouts, phone-assisted GPS).

---

## 0. The flow in one paragraph

The phone asks the band for the IDs of the files it holds for today (`8/1`) and from earlier days (`8/2`). Each reply carries a packed list of 7-byte file IDs. The phone then asks for one or more files by ID (`8/3`). The band does not answer that request on the command channel. Instead it streams each file on **channel 5**. The file is cut into chunks, and each chunk starts with a 4-byte "total, index" header. The phone joins the chunks and checks the CRC-32 at the end of the file. It then stores the file and acknowledges it with `8/5`, which carries the same ID. The band keeps a file and lists it again until it is acknowledged. There is no "end of transfer" message: the phone knows it is done when every file it asked for has arrived or timed out.

This flow is **Confirmed on a Band 10** (firmware 3.2.7), with one file requested at a time.

---

## 1. Where the data travels

### 1.1 Channels on the v2 transport

| v2 channel | Meaning |
|---|---|
| 1 | protobuf commands (the sync commands in §4 travel here) |
| 2 | bulk uploads, phone to band (watch faces, icons) |
| **5** | **activity and health files, band to phone** |

The band uses other channel numbers for features that are out of scope here.

### 1.2 Encryption on channel 5

- The DATA payload is `channel u8 | opcode u8 | body`, as on every channel ([transport.md](transport.md) §2).
- The opcode decides whether the body is encrypted, on every channel: opcode 2 means encrypted. Decrypt whenever the opcode is 2, whatever the channel.
- The scheme is the same one channel 1 uses after login: AES-128-CTR, keyed with the session decryption key, with that same key as the initial counter block. The counter restarts for every frame.
- **The whole body is encrypted, chunk header included.** Decrypt first, then read the 4-byte chunk header.
- Channel-5 frames are acknowledged at the transport level like any other DATA frame: one v2 ACK carrying the frame's sequence number.
- Whether the band ever sends channel 5 with opcode 1 (plaintext) is **Not yet confirmed on hardware**. OpenMemeBand handles both.

### 1.3 One v2 DATA frame = one chunk

Each decrypted channel-5 body is exactly one chunk (§4.5). A chunk never spans two frames, and a frame never holds two chunks.

---

## 2. File ID (7 bytes)

The same 7 bytes identify a file in ID lists, in requests, at the start of every file, and in acknowledgements.

### 2.1 Layout

| Offset | Size | Field | Notes |
|---|---|---|---|
| 0 | 4 | timestamp | u32 LE, Unix seconds (UTC). Start of the period or workout the file covers. Daily-details records run one per minute from here. |
| 4 | 1 | timezone | **signed** i8, in 15-minute blocks (`0x04` = UTC+1:00, `0xF4` = −12 = UTC−3:00). Offset in seconds = tz × 900. |
| 5 | 1 | version | Format version of this file type. It decides the header-bitmap length and the record layout (§5). |
| 6 | 1 | kind | Bit-packed, see §2.2 |

### 2.2 The kind byte (offset 6)

| Bits | Mask | Field | Values |
|---|---|---|---|
| 7 | `0x80` | type | 0 = daily / health, 1 = sport (workout) |
| 6–2 | `0x7C` | subtype: daily kind when type 0, sport layout family when type 1 | 0–31, see §2.3 and §2.4 |
| 1–0 | `0x03` | detail type | see §2.5 |

`kind = type << 7 | subtype << 2 | detailType`. To decode, take `type = kind >> 7`, `subtype = (kind & 0x7F) >> 2` and `detailType = kind & 3`.

### 2.3 Daily subtypes (type 0)

| Subtype | Name | Detail types used | Notes |
|---|---|---|---|
| 0 | daily activity | 0 details (per-minute steps, HR, …), 1 summary (day totals) | The core step and HR data. **Confirmed on a Band 10** (details v4, summary v5). |
| 1 | distribution | — | Probably never sent by the band |
| 2 | day sleep (nap) | 0 | Not seen on a test Band 10 |
| 3 | night sleep (stages and score) | 0 | Not seen on a test Band 10 |
| 4 | average | — | Probably never sent by the band |
| 5 | user profile | 0 | OpenMemeBand never requests or acknowledges it. A test Band 10 has never listed it. |
| 6 | manual measurement | 0 | On-demand SpO₂, stress, HR and similar readings |
| 7 | sleep (alternative algorithm) | 0 | Probably not produced by the Band 10 |
| 8 | all-day sleep | any | HR, SpO₂ and snore series during sleep, plus raw sleep-algorithm packets. **Confirmed on a Band 10** (v5, detail type 1). |
| 9 | abnormal-event record | 0 | Health alerts with their readings, see [spec-activity-daily.md](spec-activity-daily.md) §4a. Not seen on a test Band 10. |
| 10 | weight record | 0 | For scales |
| 11 | ECG measurement | 0 | Not a Band 10 feature |
| 31 | ECG | 0, 1 | Not a Band 10 feature |

### 2.4 Sport subtypes (type 1)

The sport subtype selects the file's **layout family**. For the newer families the exact sport is a field inside the summary ([spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §3.4).

| Subtype | Family |
|---|---|
| 1 | outdoor running (old layout) |
| 2 | outdoor walking (old layout) |
| 3 | treadmill |
| 4 | trekking / mountaineering (old layout) |
| 5 | trail running (old layout) |
| 6 | outdoor cycling (old layout) |
| 7 | indoor cycling |
| 8 | free training (container for most gym, dance, ball and leisure sports) |
| 9 | pool swimming |
| 10 | open-water swimming |
| 11 | elliptical |
| 12 | yoga |
| 13 | rowing machine |
| 14 | jump rope |
| 15 | hiking (old layout) |
| 16 | HIIT |
| 17 | triathlon |
| 18 | ball sports |
| 19 | basketball |
| 20 | golf |
| 21 | skiing |
| 22 | outdoor with steps (run, walk, hike, trail run, …) |
| 23 | outdoor without steps (cycling and other wheel or water sports) |
| 24 | rock climbing |
| 25 | diving |

Many band workouts have no subtype of their own: the band files them under one of the generic subtypes 8, 22 or 23, and the exact sport is in the summary. A test Band 10 files strength training under subtype 8 (**Confirmed on a Band 10**).

### 2.5 Detail type (bits 1–0)

| Value | Meaning | Fetch order |
|---|---|---|
| 0 | Time series (per-minute or per-second records) | 2nd |
| 1 | Totals and summary | **1st** |
| 2 | GPS track (sport only) | 3rd |
| 3 | Post-workout heart-rate recovery (sport only). No header bitmap. See [spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §5a. | last |

For daily subtype 8 the Band 10 uses detail type 1 for a file that holds per-sample series (§2.3). Do not rely on the detail type alone to choose a daily parser: use the subtype.

OpenMemeBand sorts its queue by timestamp, then timezone, type, subtype, then this fetch order, then version. That way a workout's summary is stored before its details and GPS track, which need it.

### 2.6 Examples

| Bytes | timestamp | tz | ver | kind → type / subtype / detail |
|---|---|---|---|---|
| `F0 D0 00 6B 04 05 01` | 0x6B00D0F0 = 2026-11-20 23:00:00 UTC = local midnight | +4 → UTC+1 | 5 | 0x01 → 0 daily / 0 activity / 1 summary |
| `00 FE FF 6A 04 04 00` | 0x6AFFFE00 = 2026-11-20 08:00:00 UTC | +4 → UTC+1 | 4 | 0x00 → 0 daily / 0 activity / 0 details |
| `00 FE FF 6A 04 02 18` | 0x6AFFFE00 | +4 → UTC+1 | 2 | 0x18 → 0 daily / 6 manual measurement / 0 details |
| `78 48 01 6B 04 06 DD` | 0x6B014878 = 2026-11-21 07:30:00 UTC | +4 → UTC+1 | 6 | 0xDD → 1 sport / 23 outdoor without steps / 1 summary |

All four are made-up IDs that show the shape.

### 2.7 Special cases

- **All-zero ID.** Drop an ID whose timestamp and version are both 0, and do not request it.
- **Duplicates.** The band may list the same ID in both the today reply and the earlier reply. Request it once.

---

## 3. Health body fields used by sync

`Command.10` is `Health`. It is a oneof, so put only one of these in a Command.

| Health field | Type | Used in | Meaning |
|---|---|---|---|
| 2 | bytes | 8/1 and 8/2 replies (band → phone); 8/3 request (phone → band) | A packed list of file IDs: N × 7 bytes, no separators, no count |
| 3 | bytes | 8/5 ack (phone → band); 8/4 request; possibly also in 8/1 and 8/2 replies | One file ID, exactly 7 bytes |
| 5 | message `{1 reason u32}` | 8/1 request | 1 for a background (automatic) sync, 0 otherwise |
| 39 | message RealTimeStats | 8/47 event | §6 |

---

## 4. Sync sequence

### 4.1 Commands

All of these are type 8 on channel 1, encrypted.

| T/S | Dir | Body | Reply | Meaning |
|---|---|---|---|---|
| 8/1 | P→B | `Health.5 {1: reason}` | 8/1 with `Health.2` (or `Health.3`) | List the files for **today**, which includes files still being written |
| 8/2 | P→B | none | 8/2 with `Health.2` (or `Health.3`) | List the files from **earlier days** |
| 8/3 | P→B | `Health.2` = one or more IDs | **no protobuf reply**; the files arrive on channel 5 | Send me these files |
| 8/4 | P→B | `Health.3` = exactly one ID | as 8/3 | Single-file form. Not yet confirmed on hardware. 8/3 with one ID works on a Band 10. |
| 8/5 | P→B | `Health.3` = one ID | none expected | I have this file; you may drop it |

### 4.2 Step by step

1. After login (and after the usual connect-time commands), send **8/1**.
2. Read the 8/1 reply (§4.3). Queue every ID, skipping those in §2.7 and daily subtype 5 (user profile).
3. Send **8/2** and queue its IDs the same way.
4. Request files (§4.4) and assemble each one from channel 5 (§4.5).
5. For each complete file whose CRC checks (§4.6): store the raw bytes, then send **8/5** with its ID (§4.7).
6. The sync is over when the queue is empty and the 8/2 reply has been handled (§4.9).

### 4.3 ID list replies (8/1, 8/2)

- The reply has the same type/subtype as the request.
- **Usual form:** `Health.2` holds N × 7 bytes. If the length is not a multiple of 7, reject the whole list and log it.
- **Single-ID form:** `Health.3` holds one 7-byte ID. Read `Health.2` first and fall back to `Health.3`. Whether the Band 10 ever uses field 3 here is **Not yet confirmed on hardware**.
- **Nothing to send:** neither field is present, or field 2 is empty.
- OpenMemeBand waits up to 20 s for each list.

### 4.4 Requesting files

There are two ways to request files:

| | One at a time | Batch |
|---|---|---|
| Request | 8/3 with **one** ID, then wait for that file | **One** 8/3 with every ID still wanted, concatenated |
| Next request | when the file is complete, fails, or times out | none; the band streams the files one after another |

OpenMemeBand uses **one at a time** (**Confirmed on a Band 10**). It keeps exactly one file in flight, so the chunk stream is never ambiguous, and a timeout simply moves on to the next ID. Batch mode is faster, but the order in which the band sends the files is **Not yet confirmed on hardware**. In batch mode, take each file's identity from its first 7 bytes, not from the request order.

Chunks of two files never interleave.

**Unrequested files.** Right after the phone acknowledges a file, a test Band 10 has sent a fresh copy of the daily details file that the phone had not asked for (**Confirmed on a Band 10**). Keep any complete file that arrives, store it under the ID inside the file, and keep waiting for the one you asked for.

### 4.5 How file data arrives (channel 5)

Each decrypted channel-5 body is one chunk:

| Offset | Size | Field |
|---|---|---|
| 0 | 2 | `total`: u16 LE, the number of chunks in this file |
| 2 | 2 | `index`: u16 LE, this chunk's number, **1-based** |
| 4 | n | `data`: the next n bytes of the file |

Reassembly rules:

- `index == 1` starts a new file and discards any partial one.
- Drop the chunk and reset the assembler if `index > total`, if `total` differs from the file's first chunk, or if `index` is not the previous index + 1.
- When `index == total`, the file is complete: concatenate the `data` parts in order.
- Chunk size is set by the band. It is bounded by the v2 maximum packet size from the session config (OpenMemeBand offers 0xFC00). Typical sizes are **Not yet confirmed on hardware**.

A complete file is `fileId (7) | mode (1) | header bitmap | payload | crc32 (4)` (§5). The smallest valid file is 13 bytes (empty bitmap and payload). Treat anything shorter as an error.

Example of a whole file in a single chunk (plaintext, after decryption). This is the made-up manual-samples file from [spec-activity-daily.md](spec-activity-daily.md) §5.2:

`01 00 01 00` · `00 FE FF 6A 04 02 18` · `00` · `2C FF FF 6A 12 62` · `58 00 00 6B 13 00` · `84 01 00 6B 44 5A 0E 00 00` · `13 2C 0C 97`

That is total 1 and index 1; the file ID (manual measurement, v2); the mode byte; no bitmap (v2 has none); three records; and the CRC-32 (0x970C2C13 over the first 29 file bytes).

### 4.6 Verify

- **CRC-32 (IEEE 802.3, the zlib `crc32`: reflected polynomial 0xEDB88320, init and xorout 0xFFFFFFFF)** over every byte of the file **except the last 4**. The file ID is included.
- The last 4 bytes hold the CRC as u32 LE.
- On a mismatch, drop the file and do **not** acknowledge it. Move on to the next ID; the band offers the file again next sync.
- Also check that byte 7 is `0x00`. A non-zero value means the layout is not what we expect: store the file and log it.
- If the file's ID does not match the ID that was asked for (one-at-a-time mode), log it. Store it under the ID inside the file.

### 4.7 Acknowledge (8/5)

- Send 8/5 with `Health.3` = the file's 7-byte ID, **after the raw file is safely stored**. Parsing can be redone later from the stored bytes.
- **One ack per file.** No ack is sent for the ID list itself.
- **If the phone never acks,** the file stays on the band and is listed again in the next 8/1 or 8/2 reply. Not acking risks filling the band's storage. Whether the band deletes the oldest unacked files when it is full is **Not yet confirmed on hardware**.
- **Files still being written** are acked like any other file and fetched again on later syncs. A test Band 10 lists the same all-day sleep file ID again after an ack, and the file keeps growing through the night (**Confirmed on a Band 10**). Store by ID and let a newer copy replace the older one.
- Do not request or ack daily subtype 5 (user profile).

### 4.8 Ordering, concurrency and timeouts

- Run one sync at a time per band. A new trigger while a sync is running is ignored.
- Keep at most one file in flight in one-at-a-time mode.
- Request oldest first, and for one workout: summary, then details, then GPS (§2.5).
- **Per-file timeout:** 10 s with no chunk, counted from the request and from each chunk. This matches the 10 s send timeout in the v2 session config. Then give up on that file, leave it unacked, and move on.
- Channel-1 traffic (notifications, weather requests, settings) can arrive while channel 5 is streaming. The two do not interfere.
- If the link drops mid-sync, throw away the partial file and the queue. Nothing unacked is lost; the next sync gets it again.

### 4.9 How the phone knows it is done

The band sends **no** end-of-transfer or "no more files" message. The sync is finished when all of these hold:

- the 8/1 and 8/2 replies have both been handled;
- the queue is empty;
- nothing is in flight.

An empty list (§4.3) means the band has nothing for that period.

### 4.10 Command hex examples (plaintext, before AES-CTR)

| What | Command bytes |
|---|---|
| 8/1, reason 0 (the zero is written) | `08 08 10 01 52 04 2A 02 08 00` |
| 8/1, reason 0 (zero left out, as some protobuf encoders do) | `08 08 10 01 52 02 2A 00` |
| 8/1, background sync (reason 1) | `08 08 10 01 52 04 2A 02 08 01` |
| 8/2 | `08 08 10 02` |
| 8/3 for `F0 D0 00 6B 04 05 01` | `08 08 10 03 52 09 12 07 F0 D0 00 6B 04 05 01` |
| 8/4 for the same ID | `08 08 10 04 52 09 1A 07 F0 D0 00 6B 04 05 01` |
| 8/5 ack for the same ID | `08 08 10 05 52 09 1A 07 F0 D0 00 6B 04 05 01` |
| An 8/1 reply listing two IDs (layout) | `08 08 10 01 52 10 12 0E` + 14 ID bytes, possibly followed by `Command.100` status |

Whether the band accepts the short 8/1 form is **Not yet confirmed on hardware**. OpenMemeBand sends the long form.

---

## 5. Common file envelope

Every file has the same outer shape. Only the payload differs by type.

| Offset | Size | Field | Notes |
|---|---|---|---|
| 0 | 7 | file ID | Identical to the ID in the list (§2) |
| 7 | 1 | encryption / compression mode | One nibble each (which is which is not confirmed). `0x00` (plain, uncompressed) on every file seen. |
| 8 | B | header bitmap ("validity") | B depends on type, subtype, detail type and version (§5.1). B can be 0. |
| 8 + B | … | payload | Type-specific records (see the per-type specs) |
| end − 4 | 4 | CRC-32 | §4.6 |

**Bitmap meaning.** Bit *i*, counted MSB-first across the bitmap bytes (bit 0 is `0x80` of the first byte), says whether field *i* of the type's record or summary layout is valid. A field whose bit is clear is either absent from the payload or present but invalid. Which of the two depends on the file kind; each per-type spec says which.

**Unknown version.** If the type and version pair is not in the table below, do not parse the file. Still store and ack the raw file, so it can be parsed once support is added.

### 5.1 Header bitmap length B by file kind and version

A dash means that version is not known.

**Daily (type 0)**

| Subtype / detail | v1 | v2 | v3 | v4 | v5 | v6 | Notes |
|---|---|---|---|---|---|---|---|
| 0 / 0 daily details | 4 | 4 | 5 | 6 | – | – | Band 10 sends v4 (**Confirmed on a Band 10**) |
| 0 / 1 daily summary | 2 | 2 | 3 | 3 | 4 | 5 | Band 10 sends v5 (**Confirmed on a Band 10**) |
| 2 day sleep | 1 | 1 | – | – | – | – | |
| 3 night sleep (stages) | 2 | 2 | – | – | – | – | |
| 5 profile | 2 | 2 | 2 | 2 | – | – | skip |
| 6 manual measurement | 1 | **0** | – | – | – | – | v1 has a 1-byte bitmap (`FF`), v2 has none |
| 7, 8 sleep | 1 | 1 | 1 | 1 | 2 | – | Band 10 sends v5 with a 2-byte bitmap (**Confirmed on a Band 10**) |
| 9 abnormal record | 0 | 0 | – | – | – | – | |
| 10 weight | 2 | – | – | – | – | – | |
| 11 ECG measurement | 1 | 1 | – | – | – | – | |
| 31 ECG, details / summary | 1 / 1 | – / 1 | – | – | – | – | |

**Sport (type 1), detail 0 (details)**

| Sport subtype | B by version |
|---|---|
| 1, 2, 4, 5, 15 outdoor | v1–2: 2 |
| 3 treadmill | v1–4: 2, v5: 3, v6: 4, v7–8: 5, v9–10: 6 |
| 6 outdoor cycling | v1–2: 2 |
| 7 indoor cycling | v1: 1, v2–4: 2, v5: 3, v6: 4 |
| 8, 12, 16 free training, yoga, HIIT | v1–2: 1, v3–6: 2 |
| 9, 10 swimming | v1–2: 2 |
| 11 elliptical | v1–2: 1, v3: 2 |
| 13 rowing | v1–4: 2 |
| 14 rope skipping | v1–4: 1, v5–6: 3 |
| 17 triathlon | v1–2: 0 |
| 18 ball | v1: 2 |
| 19 basketball | v1: 2 |
| 20 golf | v1: 1 |
| 21 ski | v1: 2, v2–3: 3 |
| 22 outdoor with steps | v1: 2, v2–4: 3, v5: 5, v6–7: 6, v8–9: 7 |
| 23 outdoor without steps | v1–2: 2, v3–6: 3, v7: 4 |
| 24 rock climbing | v1: 2 |
| 25 diving | v1–2: 2 |

A test Band 10 sends free-training details as v3 (**Confirmed on a Band 10**).

**Sport (type 1), detail 1 (summary)**

| Sport subtype | B by version |
|---|---|
| 1, 2, 4, 5 outdoor | v1–3: 4, v4: 5 |
| 3 treadmill | v1–3: 3, v4–5: 4, v6: 5, v7–9: 6, v10: 8, v11: 9, v12: 11, v13: 12, v14: 13 |
| 6 outdoor cycling | v1–3: 4, v4: 5 |
| 7 indoor cycling | v1–2: 2, v3–4: 3, v5–6: 5, v7: 6, v8: 7, v9: 8, v10: 9 |
| 8 free training | v1–2: 2, v3–5: 3, v6: 4, v7: 5, v8–10: 6, v11–12: 7, v13–14: 8 |
| 9, 10 swimming | v1: 2, v2–4: 3, v5–6: 4, v7: 5, v8: 8 |
| 11 elliptical | v1–2: 3, v3–6: 4, v7: 6 |
| 12 yoga | v1: 2, v2–3: 3, v4–6: 4, v7: 5 |
| 13 rowing | v1: 3, v2–4: 4, v5–7: 5, v8: 6 |
| 14 rope skipping | v1–2: 4, v3–6: 5, v7: 6 |
| 15 hiking | v1–2: 4, v3: 5 |
| 16 HIIT | v1–2: 3, v3–6: 4, v7: 5 |
| 17 triathlon | v1–4: 2 |
| 18 ball | v1: 4, v2–4: 5, v5: 6 |
| 19 basketball | v1–4: 4, v5: 5 |
| 20 golf | v1: 2, v2–4: 3 |
| 21 ski | v1: 5, v2–4: 6, v5–6: 7 |
| 22 outdoor with steps | v1: 5, v2–3: 6, v4: 7, v5–6: 9, v7–8: 12, v9: 13 |
| 23 outdoor without steps | v1–2: 5, v3–5: 6, v6: 7, v7–8: 8, v9: 9 |
| 24 rock climbing | v1–2: 7 |
| 25 diving | v1–2: 4 |

A test Band 10 sends free-training summaries as v10 (**Confirmed on a Band 10**).

**Sport, detail 2 (GPS):** v1–4: 1, v5: 2. An indoor workout or one with no fix may still produce a GPS file. It holds only the ID, the mode byte, the 1-byte bitmap and the CRC, 13 bytes in all: an empty placeholder.

**Sport, detail 3 (heart-rate recovery):** 0 for every version.

### 5.2 Worked example (manual measurement v2)

From the hex in §4.5:

| Bytes | Meaning |
|---|---|
| `00 FE FF 6A 04 02 18` | ID: 2026-11-20 08:00:00 UTC, UTC+1, v2, daily / manual / details |
| `00` | mode: plain |
| (none) | v2 has no bitmap |
| `2C FF FF 6A 12 62` | 08:05:00, SpO₂ (length 1), 98 % |
| `58 00 00 6B 13 00` | 08:10:00, stress (length 1), 0 = failed measurement |
| `84 01 00 6B 44 5A 0E 00 00` | 08:15:00, temperature (length 4): skin 36.74 °C, body 0 (absent) |
| `13 2C 0C 97` | CRC-32 = 0x970C2C13 |

The record layout is in [spec-activity-daily.md](spec-activity-daily.md) §4.

---

## 6. Realtime stats (8/45, 8/46, 8/47)

A live stream of current-day counters and heart rate, separate from file sync.

| T/S | Dir | Body | Meaning |
|---|---|---|---|
| 8/45 | P→B | none (`08 08 10 2D`) | Start streaming |
| 8/46 | P→B | none (`08 08 10 2E`) | Stop streaming |
| 8/47 | B→P | `Health.39` RealTimeStats | One update. The rate is **Not yet confirmed on hardware** (probably about 1 Hz or on change). |

Whether the band replies to 45 or 46 is **Not yet confirmed on hardware**. OpenMemeBand ignores any reply.

**RealTimeStats (`Health.39`)**, all u32 varints:

| # | Meaning |
|---|---|
| 1 | Today's cumulative step count |
| 2 | Calories (kcal), but **not** the band's daily active figure: on a Band 10 (firmware 3.2.7) it read 549 while the band's face and the synced daily summary said 453–454, at identical steps. OpenMemeBand doesn't show it once a summary exists. |
| 3 | Grows during activity. Maybe active minutes or distance (**Not yet confirmed on hardware**). |
| 4 | Current heart rate, bpm. Values ≤ 10 mean "still measuring". |
| 5 | Seen as 0. Meaning unknown. |
| 6 | Today's standing hours |

**When to use it**

- A live heart-rate or step display while the app's screen is open.
- A one-shot "measure HR now": start, wait for the first update with HR > 10, then stop.
- Keeping it running costs battery, because it implies continuous HR sensing.

**Rules**

- Keep one shared stream with reference counting. Send 8/45 when the first consumer arrives and 8/46 when the last one leaves.
- If an 8/47 arrives while nobody wants it, send 8/46. This catches a band and app that have drifted out of step.
- Assume the stream does not survive a reconnect. Send 8/45 again after reconnecting if something still needs the stream.
- It is not a substitute for file sync. History comes only from files.

---

## 7. When to sync

- **The band does not announce new daily data.** No band-initiated "new data" message is known, so the phone has to poll. (**Not yet confirmed on hardware** that nothing of the kind exists.)
- The end of a workout is announced: the band sends 8/26 with status 3 and the workout's file IDs ([spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §7.4).
- OpenMemeBand syncs:
  1. 8 s after login, so the connect-time burst (weather, music, alarms, settings) finishes first;
  2. when the user opens a health screen, at most every 5 minutes;
  3. every hour in the background while connected, with reason = 1 in 8/1;
  4. 5 s after the band reports a finished workout (8/26 status 3), so the workout files exist;
  5. every minute while a screen watches the live stream (8/45), because the stream's calories don't match the band's own figure and the screens show the daily summary's instead.
- Avoid syncing while a file upload (watch face, icons) is using the link.

---

## 8. Open questions about the band

1. Does the Band 10 ever answer 8/1 or 8/2 with `Health.3` (a single ID) instead of `Health.2`?
2. Does the band reply to 8/3, 8/5, 8/45 or 8/46 at all (for example with a `Command.100` status)? Does it send anything when a requested ID no longer exists?
3. With a multi-ID 8/3, in what order are the files sent, and is there any gap or marker between them?
4. Typical chunk size on channel 5, and whether the band ever sends channel 5 with opcode 1 (plaintext).
5. Does today's growing daily-details file keep the same ID all day?
6. Does the band delete acked files at once? Is there a cap on unacked files, and does it drop the oldest when full?
7. Does the band push anything when new daily data exists that could replace polling?
8. The RealTimeStats update rate, and the meaning of fields 3 and 5.
9. Whether 8/1 with reason 1 (background) changes what the band returns.
