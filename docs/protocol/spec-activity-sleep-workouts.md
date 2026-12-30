# Sleep and workout files, phone-assisted GPS (Band 10)

Binary layouts of the sleep and workout activity files, and the live protobuf exchange that lets a Band 10, which has no GPS of its own, record a route from the phone's location.

Scope: this document covers what is inside the files. Listing, requesting, transferring and acknowledging them is in [spec-activity-sync.md](spec-activity-sync.md). The daily activity file (type 0, subtype 0) and manual samples are in [spec-activity-daily.md](spec-activity-daily.md).

Notation:

- All integers are **unsigned little-endian** unless marked otherwise. `u8/u16/u32/u64` are 1/2/4/8 bytes. `f32` is an IEEE-754 single, LE.
- `ts` is a Unix time in seconds (UTC).
- `T/S` is a protobuf Command type/subtype. `Health.N` is field N of the Health body, which is `Command.10`. The Health body is a oneof, so send one field per Command.
- Offsets are hex from the start of the stored file. Offsets marked "+n" are relative to the start of a block.
- Facts are marked **Confirmed on a Band 10** or **Not yet confirmed on hardware** where it matters.

---

## 1. File framing shared by sleep and workout files

### 1.1 File ID (7 bytes)

Every activity file is named by a 7-byte ID. The ID is also the first 7 bytes of the file body.

| Off | Size | Type | Meaning |
|---|---|---|---|
| 0x00 | 4 | u32 | ts of the start of the record (session start, sleep bed time, or day start) |
| 0x04 | 1 | i8 | timezone offset in **15-minute units**, signed (4 = UTC+1, −20 = UTC−5) |
| 0x05 | 1 | u8 | version of the file format. Each type/subtype has its own version line. |
| 0x06 | 1 | bits | bit 7 = **type** (0 activity/health, 1 sport). Bits 6..2 = **subtype** (5 bits). Bits 1..0 = **detailType**. |

Decode the flags byte this way:

- type = byte >> 7
- subtype = (byte >> 2) & 0x1F
- detailType = byte & 0x03

Examples: `0x0C` is activity/3/0 (night sleep). `0x21` is activity/8/1 (all-day sleep as the Band 10 sends it). `0xDD` is sport/23/1 (outdoor no-step summary).

### 1.2 Stored file layout

| Part | Size | Notes |
|---|---|---|
| File ID | 7 | as above |
| Mode | 1 | encryption / compression mode, one nibble each (which is which is not confirmed). `0x00` (plain, uncompressed) on every file seen. |
| Validity bitmap | N | N depends on type, subtype, detailType and version (tables below). It is 0 for some raw files. |
| Body | rest | layout per file kind |
| CRC | 4 | CRC-32 (zlib/IEEE polynomial), u32 LE, over every byte before it |

A file is good when CRC32(file[0..len−4]) equals the last 4 bytes.

### 1.3 One-dimensional validity bitmap (summary files, sleep files)

A single-record file (a workout summary, or a sleep report) is a fixed **ordered list of fields** for its type and version. The bitmap holds one bit per field:

- Bit *i* is byte[i / 8] & (0x80 >> (i % 8)), so it is **MSB-first** within each byte.
- A field whose *since-version* is newer than the file's version is **absent**. It has no bit and no bytes.
- A field that is present **always takes its bytes**, even when its bit is 0. A 0 bit only means "ignore the value".
- Some fields are *conditional*. They exist only when an earlier field holds certain values, and they have no bit of their own. Examples are in §3.3.
- Unused bits after the last field can be anything, including 1. Ignore them.
- The bitmap length N comes from a table (§3.1 and §2.x), not from a byte count in the file. Always check that ceil(fieldBits / 8) == N. If it does not match, the version is unknown and the file must not be decoded.

### 1.4 Four-dimensional validity (workout details files)

Details files contain one record per second, and each record is a fixed sequence of **groups** of fields. The validity area has **one nibble per group**, high nibble first:

| Nibble bit | Meaning |
|---|---|
| 3 (0x8) | group is **present** in every record. Its bytes are in the record. |
| 2 (0x4) | the "high" value in the group is valid |
| 1 (0x2) | the "middle" value is valid |
| 0 (0x1) | the "low" value is valid |

Use only bit 3 to work out the layout: a group whose value bits are 0 still takes its bytes. For a single-value group (HR, distance, cadence, speed) bit 2 says whether the value can be used; OpenMemeBand ignores the value when it is 0. The altitude-change byte (§4.2) packs three values: bit 2 is the whole-km marker, bit 1 the direction and bit 0 the change. OpenMemeBand applies a change only when bits 1 and 0 are both set.

Some older details versions (§4.2) use the one-dimensional bitmap of §1.3 instead: one bit per field, and every field in every record.

### 1.5 The files this document covers

| type | subtype | detailType | Content |
|---|---|---|---|
| 0 | 2 | 0 | Daytime sleep (nap) report and stages |
| 0 | 3 | 0 | Night sleep report and stages |
| 0 | 8 | 0 or 1 | All-day sleep: HR, SpO₂, snore series and raw sleep-algorithm packets |
| 1 | sport (§3.1) | 0 | Workout details (per-second records) |
| 1 | sport | 1 | Workout summary |
| 1 | sport | 2 | Workout GPS track |
| 1 | sport | 3 | Heart-rate recovery after the workout (§5a). No validity bytes. Not seen on a test Band 10. |

Other activity subtypes (0 daily, 5 user profile, 6 manual measurements, 9 health alerts, 10 weight, 11 ECG) are not in scope.

---

## 2. Sleep files

### 2.1 Night sleep: activity / subtype 3 / detailType 0

Versions 1 and 2 exist. Both have a **2-byte** validity bitmap.

Report (one-dimensional fields in this order, one validity bit each):

| Bit | Off | Size | Field | Unit / notes |
|---|---|---|---|---|
| — | 0x08 | 2 | validity bitmap | usually `FF FF` |
| 0 | 0x0A | u8 | total sleep score | 0–100 |
| 1 | 0x0B | u8 | quality sub-score | 0–100 |
| 2 | 0x0C | u8 | duration sub-score | 0–100 |
| 3 | 0x0D | u8 | summary text code | index into localized strings. Meaning not mapped. |
| 4 | 0x0E | u8 | advice text code | as above |
| 5 | 0x0F | u16 | sleep duration | minutes asleep (deep + light + REM) |
| 6 | 0x11 | u32 | bed time | ts, start of the sleep |
| 7 | 0x15 | u32 | wake-up time | ts, end of the sleep |
| 8 | 0x19 | u8 | recovery score | 0–100. Meaning not confirmed. |
| 9 | 0x1A | u8 | "nervous" / stress score | Meaning not confirmed. |
| 10 | 0x1B | u8 | awake count | number of wake episodes |
| 11 | 0x1C | u16 | deep sleep | minutes |
| 12 | 0x1E | u16 | light sleep | minutes |
| 13 | 0x20 | u16 | REM | minutes |
| 14 | 0x22 | u16 | awake | minutes |
| 15 | 0x24 | u8 | "friendly" total score (only in **v2**) | 0–100. Use this as the main score when valid, else field 0. |

In v1 the report ends at 0x24, so the stage records start at 0x24 instead of 0x25.

Stage records follow until the CRC. Each record is 5 bytes:

| +Off | Size | Meaning |
|---|---|---|
| +0 | u32 | ts when this state starts |
| +4 | u8 | state |

Sleep states:

| Code | State |
|---|---|
| 0 | not asleep / out of bed |
| 1 | (unused) |
| 2 | deep |
| 3 | light |
| 4 | REM |
| 5 | awake |
| 6 | "sleep trace": asleep but not staged. Meaning not confirmed. |

A test Band 10 has never sent this file (§2.6).

### 2.2 Building a sleep session from the records

1. Sort the records by ts.
2. Each record *k* (except the last) starts a segment: start = ts[k], end = ts[k+1], stage = state[k].
3. The **last record is only an end marker**. Its ts should equal the wake-up time. Its state byte is ignored.
4. Drop zero-length segments. Merge neighbouring segments that have the same stage.
5. Session start = the report's bed time and session end = its wake-up time. If a report field's validity bit is clear, use the first and last record ts instead.
6. Check the result: Σ deep, light and REM segment lengths should be close to the report's sleep duration. A mismatch of a minute or two from rounding is normal.

### 2.3 Daytime sleep (nap): activity / subtype 2 / detailType 0

Version 2 has a **1-byte** validity bitmap. Version 1 is not supported. The body is:

| Off | Size | Meaning |
|---|---|---|
| 0x08 | 1 | validity |
| 0x09 | u16 | nap duration, minutes |
| 0x0B | 5 × n | (u32 ts, u8 state) records, the same as in §2.1 |

A test Band 10 has never sent this file. It records naps inside the all-day file instead (§2.5, §2.6). OpenMemeBand stores each nap file as a nap, so it never counts as the night: where a nap and a main sleep overlap, the main sleep is kept.

### 2.4 All-day sleep: activity / subtype 8 / detailType 0 or 1

Versions 1–4 have a **1-byte** validity bitmap; version 5 has **2 bytes**; version 6 has **3 bytes**. The Band 10 sends v5 (**Confirmed on a Band 10**). The Band 11 (firmware 4.200.086) sends v6 (seen in a user's log; the v6 layout below is not yet confirmed against a Band 11 file).

Fixed part. The **Bit** column is the field's validity bit (§1.3). A field takes its bytes even when its bit is 0.

| Bit | Off | Size | Field | Notes |
|---|---|---|---|---|
| — | 0x08 | 1 (v1–4), 2 (v5) or 3 (v6) | validity | |
| — | next | u8 | isSleepFinish | 1 when the sleep has ended. **No validity bit** in any version. |
| 0 | next | u32 | bed time | ts. Ignore when the bit is 0. |
| 1 | next | u32 | wake-up time | ts. Ignore when the bit is 0. |
| 2 | next | u8 | breathing quality (**v4+**) | quality of breathing during the sleep, 40–100; 0 = no value. Only filled in for long sleeps. Read 0 on a test Band 10. |
| 3 | next | u8 | sleep efficiency (**v5+**) | %, time asleep ÷ time in bed |
| 4 | next | u32 | time to fall asleep (**v5+**) | s (unit not confirmed) |
| 5 | next | u32 | time in bed (**v5+**) | s |
| 6 | next | u32 | got into bed (**v5+**) | ts |
| 7 | next | u32 | got out of bed (**v5+**) | ts |
| 8–18 | next | 24 | night HRV summary (**v6**) | u16 average (8), u16 standard deviation (9), u16 median (10), u16 lower (11), upper (12) and middle (13) percentiles, u32 time it was computed (14), u16 max (15), u16 min (16), u16 baseline max (17), u16 baseline min (18). Unit probably ms; how the band computes it is not known. |

OpenMemeBand uses the bed–wake window only when both bits are set. Without stage packets the window becomes the sleep; with them, the header fields go to the sleep that overlaps the window most, and to none when no sleep overlaps it. When the window is invalid they go to the longest sleep.

The v5 sizes (17 bytes after the quality byte) are **Confirmed on a Band 10**; the meaning of each v5 field is not yet confirmed against a real file. OpenMemeBand stores and displays efficiency, time to fall asleep, time in bed, in/out-of-bed times, and the v6 HRV summary (with personal baseline) in the Sleep view.

Next come flag fields that **have validity bits but no bytes**: HR series present, SpO₂ series present, HRV series present (only from **v6**) and snore series present (only from **v3**). For each flag that is set, one series follows, in the order HR, SpO₂, HRV, snore:

| +Off | Size | Meaning |
|---|---|---|
| +0 | u16 | sample interval, seconds |
| +2 | u16 | sample count *c* |
| +4 | u32 | ts of the first sample (**v2+**), only when *c* > 0. In v1 the series starts at the bed time. |
| +8 | c × size | HR: u8 bpm. SpO₂: u8 %. HRV: u16. Snore: 4 bytes, unit and type not confirmed (u32 dB or f32). 0 or 0xFF means no reading. |

Where the flag bits sit (isSleepFinish has no bit, so bed time is bit 0):

- **v6**: bits 19 (HR), 20 (SpO₂), 21 (HRV) and 22 (snore).
- **v5**: bits 8 (HR), 9 (SpO₂) and 10 (snore) (**Confirmed on a Band 10**).
- **v4**: bits 3, 4 and 5. **v3**: bits 2, 3 and 4. **v1–v2**: bits 2 and 3.

OpenMemeBand starts at these bits and tries a later one only when the series lengths don't line up with the start of the packets.

All bytes after the series and before the CRC are **raw sleep-algorithm packets** (§2.5).

### 2.5 Sleep-algorithm packets (inside the all-day sleep file)

The packets are back to back. Each has a 17-byte header. **Note the mixed endianness.**

| +Off | Size | Meaning |
|---|---|---|
| +0 | 4 | magic `FB FA FC FF` |
| +4 | u8 | header length (17) |
| +5 | u64 LE | ts. **Seconds** for types 0x10 and 0x11, **nanoseconds** for the others (for example 0x01 and 0x0A). |
| +13 | u8 | parity / check byte. Not verified. |
| +14 | u8 | packet type |
| +15 | u16 **BE** | payload length |
| +17 | payload | multi-byte values are **big-endian** |

Packet types:

| Type | Payload | Meaning |
|---|---|---|
| 0x00 | yes | accelerometer data (not decoded) |
| 0x01 | yes | RR intervals: one u8 per beat, in 10 ms units ([spec-hrv-vo2-load.md](spec-hrv-vo2-load.md) §2.1) |
| 0x02, 0x03 | none | fell asleep / woke up events. For all the "none" types the length field holds flags, not a byte count: the next packet starts right after the 17-byte header. |
| 0x09, 0x0C, 0x0D, 0x0E, 0x0F, 0x12 | none | markers (meaning unknown) |
| 0x0A | 4-byte records | for each record: motion, breathing rate (breaths/min), noisy-PPG flag, quality. The records cover the 10 minutes that end at the packet ts. |
| 0x0B | yes | seen on a test Band 10; meaning unknown |
| 0x10 | yes | **sleep summary** (below) |
| 0x11 | yes | **sleep stages** (below) |
| 0x65 | `01 02 07 04` | manifest / version marker |

Type 0x10 summary (packet ts in seconds):

| +Off | Size | Meaning |
|---|---|---|
| +0 | u8 | high nibble = sleep index (which sleep of the day), low nibble = wake count |
| +1 | u16 BE | total sleep, minutes |
| +3 | u16 BE | awake, minutes |
| +5 | u16 BE | light, minutes |
| +7 | u16 BE | REM, minutes |
| +9 | u16 BE | deep, minutes |
| +11 | u8 | flags. Possibly 0x10 = has REM and 0x04 = has stages; not confirmed. A test Band 10 has sent 0x01 (a sleep with no stage entries) and 0x16. |
| +12 | u8 | unknown, minutes |

Type 0x11 stages: the packet ts (seconds) is the start time. The payload is a list of u16 **BE** entries:

| Bits | Meaning |
|---|---|
| 15..12 | stage: 0 awake, 1 light, 2 deep, 3 REM, 4 not asleep |
| 11..0 | duration in minutes |

The stages run one after another from the packet ts. Note that this stage numbering is **different** from §2.1. If there are several 0x10/0x11 pairs, there are several sleeps that day, for example a night plus naps.

### 2.6 Which sleep files the Band 10 sends, and which to use

- **Seen on a test Band 10 (firmware 3.2.7):** only all-day sleep, subtype 8 **v5** with **detailType 1** (flags byte `0x21`), listed under "earlier" files. No subtype 3 or subtype 2 file appeared after a night.
- The same file ID is listed again after an ack and keeps growing through the night (about 10 KB at 03:00, 41 KB at 08:00 on one test night). Keep the newest bytes and re-parse.
- On a full night's file, the packets walk end to end with nothing skipped once marker types are read with no payload. The file held two 0x10/0x11 pairs: a shorter sleep with flags `0x01` and no stage entries, then the night with flags `0x16`. The night's 0x11 stage minutes matched its 0x10 summary exactly. isSleepFinish was still 0 at 08:00 and quality 0, which is likely why the band keeps listing the file. The file also held type **0x0B** packets (meaning unknown).
- Use **subtype 3** as the main source for a night when it exists: it has scores and exact stage times. Use the 0x10/0x11 packets in **subtype 8** for naps, and as the source for nights when subtype 3 is missing (always, on the Band 10). Take HR and SpO₂ during sleep from the subtype 8 series.
- With no subtype 3 file there is no band score. OpenMemeBand estimates one on the phone: see [sleep-score.md](sleep-score.md).
- Reject versions not listed here: the validity length would be wrong and the parse would misalign. Keep the raw file so support can be added later.
- Daily subtype 7 shares the all-day validity lengths, but its body layout is not known and no band has been seen sending it. OpenMemeBand keeps it raw and does not read it as sleep.

---

## 3. Workout summary: sport / *subtype* / detailType 1

### 3.1 Subtype = data layout family, and validity length per version

The file subtype selects the **layout family**, not the exact sport. The exact sport is in summary field 65 (§3.4).

| Subtype | Family | Validity bytes by version |
|---|---|---|
| 1, 2, 4, 5 | OutdoorSport (old run / walk / trek / trail) | v1–3: 4, v4: 5 |
| 3 | IndoorRun (treadmill) | v1–3: 3, v4–5: 4, v6: 5, v7–9: 6, v10: 8, v11: 9, v12: 11, v13: 12, v14: 13 |
| 6 | OutdoorBiking (old) | v1–3: 4, v4: 5 |
| 7 | IndoorBiking | v1–2: 2, v3–4: 3, v5–6: 5, v7: 6, v8: 7, v9: 8, v10: 9 |
| 8 | FreeTraining (container for most gym, dance, ball and leisure sports) | v1–2: 2, v3–5: 3, v6: 4, v7: 5, v8–10: 6, v11–12: 7, v13–14: 8 |
| 9, 10 | Swimming (pool, open water) | v1: 2, v2–4: 3, v5–6: 4, v7: 5, v8: 8 |
| 11 | EllipticalMachine | v1–2: 3, v3–6: 4, v7: 6 |
| 12 | Yoga | v1: 2, v2–3: 3, v4–6: 4, v7: 5 |
| 13 | RowingMachine | v1: 3, v2–4: 4, v5–7: 5, v8: 6 |
| 14 | RopeSkipping | v1–2: 4, v3–6: 5, v7: 6 |
| 15 | Hiking (old) | v1–2: 4, v3: 5 |
| 16 | HITraining | v1–2: 3, v3–6: 4, v7: 5 |
| 17 | Triathlon | not tabled |
| 18 | OrdinaryBall | not tabled |
| 19 | Basketball | not tabled |
| 20 | Golf | not tabled |
| 21 | Ski | not tabled |
| **22** | **OutdoorStep** (run, walk, hike, trail run, …) | v1: 5, v2–3: 6, v4: 7, v5–6: 9, v7–8: 12, v9: 13 |
| **23** | **OutdoorNoStep** (cycling and other wheel / water sports) | v1–2: 5, v3–5: 6, v6: 7, v7–8: 8, v9: 9 |
| 24 | RockClimbing | not tabled |
| 25 | Diving | not tabled |

For families marked "not tabled", compute the length as ceil(bits / 8) from the field list in §3.3. That calculation reproduces every tabled entry above.

The last version in each row is the newest one this document maps. A newer version can insert or drop fields in the middle of the list, so ceil(bits / 8) can still come out right while every later field is read from the wrong place. Don't decode a version newer than the table with the newest known list: keep the raw file. OpenMemeBand leaves such files unparsed and names them in its log.

### 3.2 Field dictionary

Field IDs are fixed numbers; each family's list in §3.3 sets the order and sizes.

| ID | Field | Type | Unit / scaling / notes |
|---|---|---|---|
| 1 | start time | u32 | ts. Equals the file ID ts. |
| 2 | end time | u32 | ts |
| 3 | duration | u32 | s, total |
| 4 | valid (moving) duration | u32 | s. Often marked invalid. |
| 5 | distance | u32 | m |
| 6 | active calories | u16 | kcal |
| 7 | total calories | u16 | kcal, ≥ field 6 |
| 8 | max pace (**fastest**) | u32 | s/km |
| 9 | min pace (slowest) | u32 | s/km |
| 10 | avg pace | u32 | s/km |
| 11 | avg speed | f32 | km/h |
| 12 | max speed | f32 | km/h |
| 13 | steps | u32 | |
| 14 / 15 | max / avg cadence | u16 | steps/min |
| 16 / 17 / 18 | avg / max / min HR | u8 | bpm |
| 19 / 20 | total ascent / descent | f32 | m |
| 21 / 22 / 23 | avg / max / min altitude | f32 | m |
| 25 / 107 | aerobic training effect / its level | f32 / u8 | 0.0–5.0 |
| 26 / 108 | anaerobic training effect / level | f32 / u8 | |
| 163 / 164 | "top" training effect / level | f32 / u8 | |
| 27 / 109 | VO₂ max / level | u8 / u8 | mL/kg/min |
| 28 | energy consumption | u8 | meaning unknown |
| 29 | recovery time | u16 | hours (not yet confirmed on hardware) |
| 30–34 | time in HR zones: extreme, anaerobic, aerobic, fat-burn, warm-up | u32 each | s; they add up to about field 3 |
| 158–162 | lower HR limit of those zones, same order | u8 each | bpm |
| 166–170 | time in pace zones 5..1 | u32 each | s |
| 35 | stroke count | u16 | swim |
| 36 | main swim style | u8 | 0 medley, 1 breaststroke, 2 freestyle, 3 backstroke, 4 butterfly (not confirmed) |
| 157 / 38 | avg / max stroke rate | u8 | strokes/min |
| 39 | lap (turn) count | u16 | |
| 40 / 41 | avg / best SWOLF | u16 | |
| 42 | pool length | u8 | m |
| 43–47 | rowing: strokes, avg rate, best rate, pull duration, recovery duration | u32 | |
| 48–56 | rope skipping: count, avg rate, best rate, avg / max / min jump height, air time, energy, trip-ups | mixed | |
| 57 | HR recovery rate | f32 | |
| 58–62 | ball: swings, forehand, backhand, serves, smashes | u16 | |
| 63 | rest between sets | u32 | s |
| 64 | set count | u8 | |
| 65 | **exact sport code** | u16 | §3.4 |
| 66 / 67, 68–70 | triathlon transition times; 1st/2nd/3rd sport | | |
| 74, 75–79, 80/81 | ski max slope; golf; basketball shots and dribble time | | |
| 82 / 83 | avg / max power | u16 | W |
| 84 / 85 | avg / max resistance | u8 | level |
| 86–89 | indoor-bike training zone durations | u32 | s |
| 129–136 | power zone durations, environment | | |
| 90 | course flag | u8 | When it is 252, 253 or 255, an extra **u64 course ID** with no validity bit follows. When it is 11 (OutdoorStep v7+), **u8 lactate-threshold HR + u32 lactate-threshold pace** follow, also with no bit. |
| 91 | HR zone method | u8 | 0 % of max HR, 1 % of HR reserve, 2 custom, 3 lactate threshold. Set on the band. |
| 92–99 | goals: duration s (u32), kcal (u16), distance m (u32), pace s/km (u32), cadence (u16), rounds (u16), count (u16), speed km/h (f32) | | |
| 100 | corrected distance | u32 | m (treadmill after calibration) |
| 101–106 | SpO₂ avg/max/min (%), stress avg/max/min | u8 | |
| 110 / 111 | training load / level | u16 / u8 | |
| 112 / 113 | running index / level | f32 / u8 | |
| 114 | training period / status | u8 | enum, not mapped |
| 115 / 116 | avg / max cycling cadence | u16 | rpm |
| 117 | Vitality gain | u8 | points |
| 118–124 | boxing: punches total, perfect, good, missed, max intensity (f32), max combo, hit rate | | |
| 125–128, 137–147 | running form: landing durations, valgus range, landing mode, ratios, impact, ground-contact and air times, ratios | | 140, 141, 146 and 147 are in tenths. |
| 148 | avg stride | u16 | cm |
| 149–151 | frisbee throws by force | u16 | |
| 152 | training experience | u8 | |
| 153 / 154 / 156 / 155 | race time predictions 5 km / 10 km / half / full (in that **file order**) | u16 | Units unknown, maybe minutes |
| 165 | training pressure | u16 | |
| 173 / 174 | avg / max running power | u16 | W |
| 175 / 176 | avg / max grade-adjusted pace | u32 | s/km |
| 177–197 | diving: water type, entry/exit lon and lat (f32), times, depths, rates, temperatures, OTU, CNS, PO₂, O₂ %, no-fly time | | Depths and temperatures are in tenths. |
| 198 | algorithm data source | u8 | |
| 199–205 | vertical ratio avg/min/max, vertical oscillation avg/min/max, max ground contact | u16 | 199–204 are in tenths |
| 206 / 207 | training plan ID / time | u64 / u32 | |
| 208–219 | swimming: freestyle time, breathing and pitch angles, breaststroke time, glides, breathing rate | mixed | |
| 220–222 | total repetitions, total weight, total movements | u32, u32, u16 | |
| 223–225 | target count, avg / best frequency | u16 | |
| 301–303 | avg / max / min slope | u16 | |
| 304 | power data source | u8 | |
| 305 | functional threshold power | u16 | W |
| 306 / 307 | goal: floors / floors climbed | u16 | stair climbing on a treadmill-family file |
| 390–397 | reserved | none | One validity bit each and no bytes. |

IDs from 301 up, and 390–397, are this document's own numbers for fields that have no known ID.

The training fields (25–29, 107–117, 152, 163–165) are covered in more depth in [spec-hrv-vo2-load.md](spec-hrv-vo2-load.md).

### 3.3 Field order per family

Notation: `id:size`. `f` = f32. `@v` = present from version v, `@v–w` = present from version v up to w. `[c]` = conditional on field 90, no validity bit (see field 90 above). Each field without `[c]` takes one validity bit in this order. Field 16 is u8 in all families.

| Family | Ordered fields |
|---|---|
| **OutdoorNoStep (23)** | 65:2 1:4 2:4 3:4 4:4 5:4 7:2 6:2 8:4 9:4 11:4f@5 12:4f 16:1 17:1 18:1 19:4f 20:4f 21:4f 22:4f 23:4f 25:4f 107:1@2 26:4f 108:1@2 163:4f@7 164:1@7 27:1 109:1@2 28:1 29:2 91:1 30:4 31:4 32:4 33:4 34:4 158–162:1@7 92:4 93:2 94:4 99:4f 90:1 [c course 8] 110:2@2 111:1@2 112:4f@3–8 113:1@3–8 114:1@3 153:2@6–8 154:2@6–8 156:2@6–8 155:2@6–8 117:1@4 115:2@4 116:2@4 152:1@6 165:2@7 198:1@8 301–303:2@9 304:1@9 82:2@9 83:2@9 305:2@9 129–135:4@9 |
| **OutdoorStep (22)** | 65:2 1:4 2:4 3:4 4:4 5:4 7:2 6:2 10:4@5 8:4 9:4 11:4f@5 12:4f 13:4 148:2@5 15:2@5 14:2 16:1 17:1 18:1 19–23:4f 25:4f 107:1@2 26:4f 108:1@2 163:4f@7 164:1@7 27:1 109:1@2 28:1 29:2 91:1 30–34:4 158–162:1@7 166–170:4@7 92:4 93:2 94:4 95:4 99:4f 96:2 90:1 [c course 8] [c lactate 1+4 @7] 110:2@2 111:1@2 112:4f@2 113:1@2 114:1@3 153,154,156,155:2@6 117:1@4 125:4@4 126:4@4 127:4@4 128:1@4 137–141:1@5 142–145:2@5 146:1@5 147:1@5 199–205:2@9 152:1@6 165:2@7 173:2@7 174:2@7 175:4@7 176:4@7 198:1@8 206:8@9 207:4@9 |
| FreeTraining (8) | 1:4 2:4 3:4 6:2 16:1 17:1 18:1 101–106:1@6 25:4f 107:1@7 28:1 29:2 30–34:4 158–162:1@11 7:2@2 4:4@3 26:4f@3 108:1@7 163:4f@11 164:1@11 65:2@4 90:1@5 [c course 8] 91:1@5 92:4@5 93:2@5 110:2@7 111:1@7 117:1@8 118–121:2@8 122:4f@8 123:2@8 124:1@8 149–151:2@9 152:1@10 165:2@11 206:8@12 207:4@12 220:4@13 221:4@13 222:2@13 223–225:2@14 |
| IndoorRun (3) | 1:4 2:4 3:4 5:4 6:2 10:4@10 8:4 9:4 13:4 148:2@10 15:2@10 14:2 16:1 17:1 18:1 25:4f 107:1@7 27:1 109:1@7 28:1 29:2 30–34:4 158–162:1@12 166–170:4@12 7:2@2 4:4@3 26:4f@3 108:1@7 163:4f@12 164:1@12 65:2@6 90:1@4 [c course 8] 91:1@4 92:4@4 93:2@4 94:4@4 95:4@4 99:4f@6 96:2@4 306:2@14 100:4@5 110:2@7 111:1@7 112:4f@7 113:1@7 114:1@8 153,154,156,155:2@11 117:1@9 125–127:4@9 128:1@9 137–141:1@10 142–145:2@10 146:1@10 147:1@10 199–205:2@13 152:1@11 165:2@12 173:2@12 174:2@12 206:8@13 207:4@13 307:2@14 19–22:4f@14 390–397:0@14 |
| HITraining (16) | 1:4 2:4 3:4 6:2 16:1 17:1 18:1 25:4f 107:1@4 28:1 29:2 30–34:4 158–162:1@7 7:2 63:4 57:4f 64:1 4:4@2 26:4f@2 108:1@4 163:4f@7 164:1@7 90:1@3 [c course 8] 91:1@3 92:4@3 93:2@3 110:2@4 111:1@4 117:1@5 152:1@6 165:2@7 |
| RowingMachine (13) | 1:4 2:4 3:4 6:2 16:1 17:1 18:1 25:4f 107:1@5 28:1 29:2 30–34:4 158–162:1@8 7:2 43–47:4 63:4 64:1 4:4@2 26:4f@2 108:1@5 163:4f@8 164:1@8 90:1@3 [c course 8] 91:1@3 92:4@3 93:2@3 98:2@4 110:2@5 111:1@5 117:1@6 152:1@7 165:2@8 |
| EllipticalMachine (11) | 1:4 2:4 3:4 6:2 13:4 15:2@6 14:2 16:1 17:1 18:1 25:4f 107:1@4 28:1 29:2 30–34:4 158–162:1@7 7:2 63:4@7 64:1@7 4:4@2 26:4f@2 108:1@4 163:4f@7 164:1@7 90:1@3 [c course 8] 91:1@3 92:4@3 93:2@3 96:2@3 110:2@4 111:1@4 117:1@5 152:1@6 165:2@7 |
| IndoorBiking (7) | 1:4 2:4 3:4 5:4@5 6:2 12:4f@5 16:1 17:1 18:1 25:4f 107:1@6 28:1 29:2 30–34:4 158–162:1@10 7:2@2 4:4@3 26:4f@3 108:1@6 163:4f@10 164:1@10 90:1@4 [c course 8] 91:1@4 92:4@4 93:2@4 94:4@5 115:2@5 116:2@5 82:2@5 83:2@5 84:1@5 85:1@5 86–89:4@5 110:2@6 111:1@6 112:4f@7 113:1@7 114:1@7 153,154,156,155:2@9 27:1@7 109:1@7 117:1@8 129–136:4@8 152:1@9 165:2@10 |
| Swimming (9, 10) | 1:4 2:4 3:4 5:4 6:2 10:4@7 8:4 9:4 28:1 29:2 35:2 36:1 157:1@7 38:1 39:2 40:2 41:2 42:1 7:2@2 4:4@3 92:4@4 93:2@4 94:4@4 95:4@4 97:2@4 25:4f@5 107:1@5 26:4f@5 108:1@5 110:2@5 111:1@5 117:1@6 152:1@7 208:2@8 209–212:1@8 213:2@8 214:2@8 215:1@8 216:1@8 217:2@8 218:2@8 219:1@8 198:1@8 16–18:1@8 91:1@8 30–34:4@8 158–162:1@8 |
| RopeSkipping (14) | 1:4 2:4 3:4 6:2 16:1 17:1 18:1 25:4f 107:1@4 28:1 29:2 30–34:4 158–162:1@7 7:2 48:4 49:4 50:4 63:4 51–55:4 64:1 4:4@2 26:4f@2 108:1@4 163:4f@7 164:1@7 90:1@3 [c course 8] 91:1@3 92:4@3 93:2@3 98:2@3 56:2@3 110:2@4 111:1@4 117:1@5 152:1@6 165:2@7 |
| Yoga (12) | 1:4 2:4 3:4 6:2 16:1 17:1 18:1 25:4f 107:1@4 28:1 29:2 30–34:4 158–162:1@7 7:2 4:4@2 26:4f@2 108:1@4 163:4f@7 164:1@7 90:1@3 [c course 8] 91:1@3 92:4@3 93:2@3 110:2@4 111:1@4 117:1@5 152:1@6 165:2@7 |
| OutdoorSport (1, 2, 4, 5) | 1:4 2:4 3:4 5:4 6:2 8:4 9:4 12:4f 13:4 14:2 16:1 17:1 18:1 19–23:4f 25:4f 27:1 28:1 29:2 30–34:4 7:2@2 4:4@3 26:4f@3 90:1@4 [c course 8] 91:1@4 92:4@4 93:2@4 94:4@4 95:4@4 96:2@4 |
| OutdoorBiking (6) | as OutdoorSport without 13, 14 and 96 |
| Hiking (15) | as OutdoorSport, but every since-version is one lower: 7 from v1, 4 and 26 from v2, 90 and the goals from v3. The byte totals per version are the same as with the OutdoorSport versions, so a wrong table goes unnoticed in the length check. |
| Others (17–21, 24, 25) | not mapped |

Notes:

- OutdoorNoStep v9 drops the running index and the race predictions, and IndoorRun v14 inserts a field in the middle. Don't read either with the previous version's list.
- FreeTraining from v11 also has the course ID when field 90 is 251.
- The newest versions (IndoorRun v14, FreeTraining v13–14, Swimming v8, OutdoorNoStep v9) are **Not yet confirmed on hardware**.
- The OutdoorNoStep v6 field list has 52 bits, so the validity is 7 bytes. The example in §8.2 uses that layout.
- Payload length check: 8 + validity + Σ sizes of the present fields (+ conditional fields) + 4 CRC = file length. Log any bytes left over.
- The FreeTraining v10 list decodes a test Band 10's strength-training summaries with no bytes left over (**Confirmed on a Band 10**).

### 3.4 Exact sport code (field 65)

Field 65 carries the band's sport code. Only the families 3 (from v6), 8 (from v4), 22 and 23 have field 65 (§3.3). For the other families the file subtype **is** the sport code.

| Code | Sport |
|---|---|
| 1 | outdoor running |
| 2 | outdoor walking |
| 3 | treadmill |
| 4 | trekking |
| 5 | trail running |
| 6 | outdoor cycling |
| 7 | indoor cycling |
| 8 | freestyle training |
| 9 | pool swimming |
| 10 | open-water swimming |
| 11 | elliptical |
| 12 | yoga |
| 13 | rowing machine |
| 14 | jump rope |
| 15 | hiking |
| 16 | HIIT |
| 17 | triathlon |

The codes 100 and up (water, outdoor, fitness, dance, combat, ball, winter, leisure and mind sports, and a few others) are listed in [sport-types-and-hr-zones.md](sport-types-and-hr-zones.md) §3. A test Band 10 sends strength training as code 308 in a FreeTraining (subtype 8) file (**Confirmed on a Band 10**).

Display rule: use field 65 when its bit is valid and the value is known. Otherwise use the subtype (22 → "outdoor workout" with steps, 23 → "outdoor workout" without steps, and so on).

### 3.5 Band 10 observations

| File | Version | Status |
|---|---|---|
| FreeTraining summary, subtype 8 (sport code 308, strength training) | v10 | **Confirmed on a Band 10** |
| FreeTraining details, subtype 8 | v3 | **Confirmed on a Band 10** |
| OutdoorStep (22) summary for running and walking | v8 or v9 expected | Not yet confirmed on hardware |
| OutdoorNoStep (23) summary and details for cycling | v6 or later expected | Not yet confirmed on hardware |
| IndoorRun (3) | v11–v13 expected | Not yet confirmed on hardware |

---

## 4. Workout details: sport / *subtype* / detailType 0

### 4.1 Layout

| Part | Size | Notes |
|---|---|---|
| File ID + mode byte | 8 | |
| Group validity | per table | one nibble per group (§1.4), or one bit per field for the versions marked below |
| Segment × n | | until the CRC |
| CRC | 4 | |

Details validity length (bytes) by family and version:

| Family | Validity bytes by version |
|---|---|
| OutdoorStep (22) | v1: 2, v2–4: 3, v5: 5, v6–7: 6, v8–9: 7 |
| OutdoorNoStep (23) | v1–2: 2, v3–6: 3, v7: 4 |
| FreeTraining (8) | v1–2: 1 (one bit per field), v3–6: 2 |
| IndoorRun (3) | v1–4: 2, v5: 3, v6: 4, v7–8: 5, v9–10: 6 |
| RowingMachine (13) | v1–4: 2 |
| HITraining (16) | v1–2: 1 (one bit per field) |
| Yoga (12) | v1: 1 (one bit per field) |
| EllipticalMachine (11) | v1–2: 1, v3: 2 |
| IndoorBiking (7) | v1: 1 (one bit per field), v2–4: 2, v5: 3, v6: 4 |

As with summaries (§3.1), a version newer than the last one listed is not decoded: newer versions change group sizes and the segment summary. Keep the raw file. OpenMemeBand doesn't decode EllipticalMachine v1–2 either: their record layout is not known.

**Segments.** A new segment starts after each pause and after each lap or interval.

| +Off | Size | Field | Notes |
|---|---|---|---|
| +0 | f32 | starting altitude, m | **OutdoorStep and OutdoorNoStep only** |
| next | u32 | record count *r* | |
| next | u32 | segment start | ts of record 0 |
| next | … | segment summary | per family, below |
| next | r × recordSize | records | record *k* is at segment start + *k* seconds |
| next | g × recordSize | rest records | **interval header only** (below) |

Segment summary fields (in order):

| Family | Fields (`@v` = from version v) |
|---|---|
| OutdoorStep | state u8, distance u32 m @v3, duration u32 s @v7, steps u32 @v6, pace u16 s/km @v6 |
| OutdoorNoStep | state u8, distance u32 m @v2, duration u32 s @v5, speed u16 (0.1 km/h) @v4 |
| IndoorRun | state u8 @v2, distance u32 @v4, duration u32 @v8, pace u16 @v7, floors u16 @v10, ascent u32 (0.1 m) @v10 |
| FreeTraining | state u8 @v2, duration u32 @v4, then 6 bytes @v5 and 9 more @v6 that OpenMemeBand skips |
| EllipticalMachine | state u8 @v3 |
| Yoga | none |
| HITraining | state u8 @v2 |
| RowingMachine | state u8 @v2, stroke count u32 @v3 |
| IndoorBiking | state u8 @v3, distance u32 @v4 |

The OutdoorNoStep v5 segment header is therefore 4 + 4 + 4 + 1 + 4 + 4 + 2 = **23 bytes**.

**Interval header (HITraining v1, RowingMachine v1).** These versions have no segment summary. Each segment header is 13 bytes instead:

| +Off | Size | Field | Notes |
|---|---|---|---|
| +0 | u32 | record count *r* | |
| +4 | u32 | segment start | ts of record 0 |
| +8 | u8 | group end | non-zero when this segment closes an interval group |
| +9 | u32 | group record count *n* | records in the whole group, rest included |

A group can span several segments. Count the records of every segment since the last group end, this one included (*a*). When the group-end byte is set and *n* > *a*, then *g* = *n* − *a* rest records follow this segment's records, with no header of their own. Rest record *k* is at segment start + *r* + *k* seconds. Then start counting again from 0. OpenMemeBand returns the rest records as a segment of their own.

The state byte: bit 7 = how the segment ended (0 pause, 1 end of a segment such as an interval or lap), bits 6..0 = segment type: 127 normal, 32 auto lap, 33 manual lap; small values are interval or plan phases:

| Type | Phase |
|---|---|
| 0 | warm-up |
| 1 | training |
| 2 | rest |
| 3 | cool-down |
| 4–9 | brisk walk, jog, medium run, fast run, activity, extreme run (running courses) |
| 10 / 11 / 12 | run / walk / rest (training plans) |

So 0x7F is a normal segment that ended with a pause or with the workout, and 0x81 and 0x82 end a training and a rest interval. The phases and laps are **Not yet confirmed on hardware**.

How OpenMemeBand uses it (`WorkoutLaps`):

- A **pause** is a gap between two segments of more than 5 s, or of 2 s or more when the first one's bit 7 is 0.
- A **lap** is every segment up to and including one with bit 7 set, so a pause doesn't split a lap. Two different phases are always two laps. A workout with fewer than two laps shows none.
- A lap's distance is the segment's own when it has one segment, otherwise the sum of its records.

### 4.2 Per-second record groups

Each row is one group (one validity nibble), in order. A record holds only the groups whose bit 3 is set.

**OutdoorStep (22):**

| # | Size | Content |
|---|---|---|
| 1 | 1 | high nibble = calories in this second, low nibble = steps in this second |
| 2 | 1 | HR bpm (0 or 0xFF = none) |
| 3 | 1 | altitude change: bit 7 = whole-km marker, bit 6 = direction (1 up, 0 down), bits 5..0 = change in **decimetres** |
| 4 | 1 | distance in this second, **decimetres** |
| 5 | 1 | stride, cm (@v2) |
| 6 | 4 | u32 packed (@v4): bits 31..26 landing impact (÷10 g), bits 25..13 ground contact ms, bits 12..0 air time ms |
| 7 | 1 | contact/air ratio ÷10 (@v5) |
| 8 | 1 | cadence, steps/min (@v5) |
| 9 | 2 | pace, s/km (@v5) |
| 10 | 2 | grade-adjusted pace (@v6) |
| 11 | 2 | running power, W (@v6) |
| 12 | 2 | vertical ratio (@v8) |
| 13 | 2 | vertical oscillation (@v8) |

That is 21 bytes per record at v8. In v9 a record is 25 bytes, because two groups are wider (**Not yet confirmed on hardware**):

| # | Size | Content from v9 |
|---|---|---|
| 3 | 4 | the altitude itself, i32 in 0.1 m; 655350 = none. Valid when nibble bit 2 is set. |
| 4 | 2 | bit 15 = whole-km marker (nibble bit 2), bits 14..0 = distance in this second, decimetres (nibble bit 1) |

**OutdoorNoStep (23):** calories u8; HR u8; altitude-change byte (as above); distance in this second u8, **metres** (not dm); speed u16 ÷10 km/h (@v3); cycling cadence u8 rpm (@v3); power u16 W (@v7). That is 7 bytes at v3–5. From v6 altitude and distance are wide, as in OutdoorStep v9, with the distance still in **metres**: 11 bytes at v6, 13 at v7.

**IndoorRun (3):** cal/steps nibbles; HR; distance dm; stride (@v3); packed u32 (@v5); ratio, cadence, pace (@v6); running power (@v7); vertical metrics (@v9); altitude i32 0.1 m (@v10). That is 12 bytes at v6.

**Others:**

FreeTraining v1–2, HITraining v1–2, Yoga v1 and IndoorBiking v1 have a 1-byte bitmap with one bit per field (§1.3): bit 0 HR, bit 1 calories. Both bytes are in every record, HR first, even when a bit is 0.

| Family | Groups |
|---|---|
| FreeTraining | v1–2: HR, calories, one bit each. v3+: HR, calories, SpO₂ %, stress, one nibble each. 1 byte each. |
| HITraining, Yoga, Triathlon | HR, calories |
| IndoorBiking v1 | HR, calories, one bit each |
| EllipticalMachine | cal/steps nibbles, HR, cadence (@v3) |
| IndoorBiking (v2+) | cal/revolutions nibbles, HR, distance dm, resistance, power u16 (@v5), speed u16 (@v6), cadence (@v6) |
| RowingMachine | v1–3: HR, calories, stroke byte. v4: HR, calories, stroke rate. 1 byte each. |

Derived values:

- Altitude at second *k*, in the versions with a one-byte change = segment starting altitude + Σ signed changes up to *k* (dm ÷ 10).
- Cumulative distance = Σ per-second distances. Divide by 10 for every family except OutdoorNoStep, which is already in metres.

---

## 5. Workout GPS track: sport / *subtype* / detailType 2

| Part | Size | Notes |
|---|---|---|
| File ID + mode byte | 8 | |
| Validity | 1 (v1–4), 2 (v5) | bits MSB-first: time, longitude, latitude, accuracy, speed, GPS-source (a flag with no bytes), altitude, HDOP |
| Point count | 4 | u32, from v4 |
| Points | n × size | |
| Extra data | rest | from v4: u8 type, and unless that is 0 a u32 length and that many bytes. OpenMemeBand skips it. |
| CRC | 4 | |

Point layout (each field present only from the version shown):

| +Off | Size | Field | From | Notes |
|---|---|---|---|---|
| +0 | u32 | ts | v1 | |
| +4 | f32 | **longitude**, degrees | v1 | **longitude comes before latitude** |
| +8 | f32 | latitude, degrees | v1 | |
| +12 | f32 | horizontal accuracy, m | v2 | |
| +16 | u16 | bits 15..4: speed × 0.1 m/s. Bits 3..0: GPS source (0 = phone, probably). | v2 | source values not confirmed |
| +18 | f32 | altitude, m | v3 | |
| +22 | f32 | HDOP | v3 | |
| +26 | u8 | running-track lane | v5 | |

Point size: v1 12 bytes, v2 18 bytes, v3–4 26 bytes, v5 27 bytes. v4 is known for OutdoorStep (22) and OutdoorNoStep (23), v5 for OutdoorStep only; both are **Not yet confirmed on hardware**. Other families in these versions stay raw.

Rules:

- Reject the file unless the time, longitude and latitude bits are all set.
- Skip points at (0, 0): no fix.
- A 13-byte file (ID, mode byte, validity, CRC, no points) is normal for indoor sports or when there was never a fix.
- An f32 has about 1–2 m of precision at typical latitudes. That is fine for display; do not use it to rebuild exact distances.
- Triathlon (17) and skiing (21) split the points into blocks, in every version. Each block is: u8 block type, u32 point count, then that many points. Skiing block types: 1 run, 2 lift, 3 unknown; triathlon: the leg. OpenMemeBand reads the points of every block and drops the type. **Not yet confirmed on hardware.**

---

## 5a. Heart-rate recovery: sport / *subtype* / detailType 3

**Not yet confirmed on hardware.** Version 1, no validity bytes. Body:

| Offset | Type | Meaning |
|---|---|---|
| 0 | u32 | Start, Unix seconds: the end of the workout |
| 4 | u8 | Recovery rate |
| 5 | u8 | Ratio, in tenths |
| 6 | u16 | Number of readings n |
| 8 | n × u8 | Heart rate in bpm, one a second; 0 and 255 = no value |

What the band's own rate and ratio are measured over isn't known, so OpenMemeBand doesn't use them. It shows the heart rate over the hour after the workout, and at 3, 5, 10, 30 and 60 minutes:

1. **The end:** the first reading of this file, or without it the workout's last reading in its final minute (else the all-day reading from that minute).
2. **After it:** the readings of this file while they last, then the all-day per-minute readings. A per-minute reading stands for the middle of its minute.
3. **Each moment** takes the nearest reading, at most 30 s off at 3 and 5 minutes, 1 min at 10, 3 min at 30 and 5 min at 60. A moment without one is left out.
4. **The first minute's drop** comes only from this file (at most 5 s off). Per-minute readings are too far apart for it.
5. Readings more than 3 min apart aren't joined on the chart, and readings after the start of the next workout don't count.
6. If there is no reading at the end, or none in the hour after it, no recovery is shown.

---

## 6. Joining summary, details and GPS

- All three files of one workout have the **same file ID except the detailType bits** (and possibly the version byte): the same ts, tz, type and subtype. Use ts + subtype as the workout key.
- The summary's field 1 start time equals the file ID ts.
- When a workout ends, the band's 8/26 status message (§7.4) carries the 7-byte IDs of the workout's files in field 5. Fetch exactly those.
- Fetch the summary first, then details, then GPS. The summary is enough to show a workout.
- Matching samples in time: details record *k* of a segment is at segment start + *k*. GPS points carry their own ts. Join HR, cadence and altitude onto a track point by the **same or nearest second**. Ignore gaps over 5 s, which are pauses (between details segments).
- Pause intervals come from the gaps between details segments (and from the 8/26 pause/resume events when they were seen live).

---

## 7. Phone-assisted GPS (live)

The Band 10 has no GNSS. At the start of a workout it asks the phone for location. If the phone agrees, the band records the phone's fixes into its own GPS file (§5).

The band sends this request (8/30) at the start of **every** workout, including indoor and strength workouts (**Confirmed on a Band 10**). The phone should only lend its location to sports that have a route: see [sport-types-and-hr-zones.md](sport-types-and-hr-zones.md) §2.

### 7.1 Messages

| T/S | Dir | Health field | Content |
|---|---|---|---|
| 8/30 | band→phone | 25 WorkoutOpen | 1 sport (§3.4 code), 2 supported protocol versions, 3 main sport (for multisport; equal to field 1 otherwise) |
| 8/30 | phone→band | 26 WorkoutOpenReply | 1 code, 2 selected version, 3 location accuracy |
| 8/26 | band→phone | 20 WorkoutStatus | 1 ts, 2 {1 tz: sint32 quarter-hours}, 3 sport, 4 status, 5 bytes: file IDs (7 bytes each, on finish), 6 versions, 7 targets, 8 course, 9 wear mode, 11 extra finish data |
| 8/26 reply | phone→band | 21 | 1 code, 2 ids, 3 status, 4 gpsAccuracy, 5 selected version, 6 wear mode, 7 extra. Optional; OpenMemeBand does not send it. Whether the band uses it is **Not yet confirmed on hardware**. |
| 8/48 | phone→band | 40 WorkoutLocation | one fix (§7.2) |
| 8/49 | phone→band | 41 WorkoutStatsPhone | stats the phone works out (§7.3) |
| 8/50 | band→phone | 42 WorkoutStatsWatch | live stats, about once a second (§7.3) |
| 8/29 | phone→band | (empty) | query the workout in progress. The reply is Health.24. |
| 8/29 reply | band→phone | 24 | 1 sport, 2 ts, 3 tz, 4 duration, 5 paused, 6 bool, 7 version, 8 app launched, 9 targets, 10 course. Some firmware may instead use {1 status, 2 ts, 3 {1 sport}}. **Not yet confirmed on hardware.** |
| 8/27 | phone→band | 22 | old v1 phone data: 1 distance, 2 pace, 3 accuracy |
| 8/56 | phone→band | — | vibrate. Payload not mapped. |

8/26 status values: 0 started, 1 paused, 2 resumed, 3 finished. The 8/29 reply may order paused and resumed the other way (**Not yet confirmed on hardware**).

8/30 reply **code**:

| Code | Meaning | When to send it |
|---|---|---|
| 0 | OK | location running and first fix received; also for a sport that needs no route (§7.4) |
| 1 | busy | the phone is already running another sport |
| 2 | sport/state mismatch | |
| 3 | no permission | location turned off in the app, or fine location not granted |
| 4 | sport unsupported | |
| 5 | insufficient accuracy | background location not granted, or approximate location only |
| 6 | charging | |
| 7 | low battery | |
| 8 | version unsupported | none of the offered versions is acceptable |
| 9 | wear mode mismatch | |
| 10 | unknown | |

**Accuracy** in the reply: 0 low or none, 1 medium, 2 high, 10 unknown.

### 7.2 WorkoutLocation (8/48), Health.40

| # | Wire type | Meaning |
|---|---|---|
| 1 | varint | accuracy level (same scale as the reply accuracy). OpenMemeBand sends 2 for ≤ 20 m, 1 for ≤ 50 m, 0 above, and 10 when the fix has no accuracy. |
| 2 | varint | fix ts, seconds |
| 3 | double | longitude |
| 4 | double | latitude |
| 5 | double | altitude, m. Only for real GNSS fixes that have one. |
| 6 | float | speed, m/s |
| 7 | float | bearing, degrees |
| 8 | float | horizontal accuracy, m |
| 9 | float | vertical accuracy, m |

Rate: **one fix per second**. Ask Android for 1000 ms updates and forward every fix, dropping a fix whose ts equals the last one sent. Send only fixes with a real position. Omit fields you do not have; do not send 0.

### 7.3 Live stats

8/50 WorkoutStatsWatch (Health.42, band→phone): 1 HR, 2 calories, 3 steps, 4 distance m, 5 {1 bool, 2 int}, 6 stride, 7 revolutions, 8 frequency (cadence), 9 running style, 10 impact, 11 ground-contact time, 12 air time, 13 contact/air ratio, 14 current pace, 15 current speed (float), 16 and 17 unknown. Fields beyond 1–4 are **Not yet confirmed on hardware**.

Example (made up): `08 08 10 32 52 0D D2 02 0A 08 78 10 55 18 DC 0B 20 B0 09`. This is type 8, subtype 50, Health.42 {1: 120, 2: 85, 3: 1500, 4: 1200}.

8/49 WorkoutStatsPhone (Health.41, phone→band): 1 duration s, 2 HR (255 = unknown), 3 kcal, 4 distance m, 5 pace, 6 avg pace, 7 steps, 8 stride, 9 stride rate, 10 and 11 float, 12 reminder: per-km duration, 13 reminder: per-km pace, 14 reminder: pace, 15 reminder: HR, 16–19 unknown. It is meant for workouts the phone leads. OpenMemeBand does not send it. Whether the Band 10 shows a better distance with it is **Not yet confirmed on hardware**.

### 7.4 Sequence

| Step | Who | What |
|---|---|---|
| 1 | user | starts a workout on the band |
| 2 | band | **8/30** WorkoutOpen {sport, versions, main sport}. The band waits, may show "connecting GPS", and **repeats** the request until it gets a reply. |
| 3a | phone | Sport without a route (indoor, strength, …): reply **8/30** {code 0, version 2, accuracy 0} at once and lend no location. |
| 3b | phone | Location not allowed: reply **8/30** {code 3, version 2, accuracy 10} at once. The band then records without a route. |
| 3c | phone | Allowed: start location updates at 1 Hz (high accuracy). On the **first fix** reply **8/30** {code 0, version 2, accuracy 2}. Send the 8/48 for that fix immediately. |
| 4 | band | **8/26** status 0 started {ts, tz, sport}. |
| 5 | phone | **8/48** for every new fix (1 Hz) until stop. |
| 6 | band | **8/50** about every second. If none arrives for 60 s, treat the workout as over and stop location. |
| 7 | band | **8/26** status 1 paused and 2 resumed. Keeping location on while paused is safe. |
| 8 | band | **8/26** status 3 finished, with field 5 = file IDs. The phone stops location and starts the file sync for those IDs (§6). |

Edge cases:

- **Reconnect mid-workout:** the band does not resend 8/30 or 8/26 started. Restart location as soon as an 8/50 arrives with no active session. Optionally send 8/29 to learn the sport and start time.
- **Firmware that stops repeating 8/30 early:** the first reply must arrive quickly. Send "OK" from the last known fix if it is under about 10 s old. OpenMemeBand otherwise sends OK after 4 s even without a fix, then streams fixes. Whether the band accepts OK before the first fix is **Not yet confirmed on hardware**.
- **Android:** the phone needs fine location, background location (the screen may be off for the whole run), and a **foreground service of type `location`** while streaming. Show that service's notification only during a workout.
- **Versions:** the band offers a version set in 8/30 field 2. OpenMemeBand selects 2 when offered, else the highest. Version 3 may belong to a "synthetic workout" mode (**Not yet confirmed on hardware**).

Example messages (built by hand, not captured from a band):

| Message | Hex |
|---|---|
| Band open, cycling, v2 | `08 08 10 1E 52 09 CA 01 06 08 06 10 02 18 06` |
| Phone reply OK, v2, high accuracy | `08 08 10 1E 52 09 D2 01 06 08 00 10 02 18 02` |
| Band started, ts 1795246200, UTC+1, sport 6 | `08 08 10 1A 52 11 A2 01 0E 08 F8 90 85 D8 06 12 02 08 08 18 06 20 00` |
| Phone location: level 2, ts 1795246260, lon 13.405, lat 52.52, speed 5.6 m/s, horizontal accuracy 4 m | `08 08 10 30 52 27 C2 02 24 08 02 10 B4 91 85 D8 06 19 8F C2 F5 28 5C CF 2A 40 21 C3 F5 28 5C 8F 42 4A 40 35 33 33 B3 40 45 00 00 80 40` |

---

## 8. Worked examples (for unit tests)

Both files were built by hand from the layouts above. Both decode round-trip, and both CRCs were checked with zlib CRC-32.

### 8.1 Night sleep, activity/3/0, v2, 96 bytes

File ID `38 C5 00 6B 04 02 0C`: ts 1795212600 (2026-11-20 22:10 UTC), tz +4 (UTC+1), version 2, flags 0x0C (activity, subtype 3, detailType 0).

```
0000  38 C5 00 6B 04 02 0C 00 FF FF 52 50 55 01 02 B3
0010  01 38 C5 00 6B 58 2C 01 6B 4B 14 01 5F 00 0E 01
0020  46 00 05 00 52 38 C5 00 6B 03 40 CC 00 6B 02 F8
0030  D7 00 6B 03 B0 E3 00 6B 04 B8 EA 00 6B 03 20 FB
0040  00 6B 02 AC 05 01 6B 05 D8 06 01 6B 03 40 17 01
0050  6B 04 A0 20 01 6B 03 58 2C 01 6B 05 D2 37 BA D4
```

| Off | Bytes | Field | Value |
|---|---|---|---|
| 0x08 | `FF FF` | validity | all 16 fields valid |
| 0x0A | `52` | total score | 82 |
| 0x0B | `50` | quality | 80 |
| 0x0C | `55` | duration score | 85 |
| 0x0D / 0x0E | `01 02` | summary / advice codes | 1 / 2 |
| 0x0F | `B3 01` | sleep duration | 435 min |
| 0x11 | `38 C5 00 6B` | bed time | 1795212600 (22:10Z) |
| 0x15 | `58 2C 01 6B` | wake-up time | 1795239000 (05:30Z) |
| 0x19 / 0x1A / 0x1B | `4B 14 01` | recovery / nervous / awake count | 75 / 20 / 1 |
| 0x1C | `5F 00` | deep | 95 min |
| 0x1E | `0E 01` | light | 270 min |
| 0x20 | `46 00` | REM | 70 min |
| 0x22 | `05 00` | awake | 5 min |
| 0x24 | `52` | friendly score | 82 |
| 0x25–0x5B | 11 × 5 bytes | stage records | below |
| 0x5C | `D2 37 BA D4` | CRC-32 | 0xD4BA37D2 |

Expected segments (UTC):

| Start | End | Stage |
|---|---|---|
| 22:10 | 22:40 | light |
| 22:40 | 23:30 | deep |
| 23:30 | 00:20 | light |
| 00:20 | 00:50 | REM |
| 00:50 | 02:00 | light |
| 02:00 | 02:45 | deep |
| 02:45 | 02:50 | awake |
| 02:50 | 04:00 | light |
| 04:00 | 04:40 | REM |
| 04:40 | 05:30 | light |

The record at 05:30 (state 5) is the end marker. Totals: deep 95, light 270, REM 70, awake 5, which match the report fields. Asleep = 435 and in bed = 440.

### 8.2 Workout summary, sport/23/1 (outdoor cycling), v6, 158 bytes

File ID `78 48 01 6B 04 06 DD`: ts 1795246200 (2026-11-21 07:30 UTC), tz +4, version 6, flags 0xDD (sport, subtype 23, detailType 1). The validity is 7 bytes (52 field bits).

```
0000  78 48 01 6B 04 06 DD 00 F7 FF FF 5F FB 90 80 06
0010  00 78 48 01 6B 05 57 01 6B 8D 0E 00 00 10 0E 00
0020  00 B6 4E 00 00 62 02 08 02 5F 00 00 00 A4 01 00
0030  00 33 33 A1 41 CD CC 18 42 8A AB 5C 00 80 38 43
0040  00 00 33 43 33 33 51 42 9A 99 C1 42 00 00 F8 41
0050  66 66 46 40 03 9A 99 99 3F 01 00 00 00 1C 00 00
0060  78 00 00 00 84 03 00 00 DC 05 00 00 20 03 00 00
0070  95 01 00 00 10 0E 00 00 F4 01 20 4E 00 00 00 00
0080  00 00 00 60 00 02 00 00 00 00 00 00 00 00 00 00
0090  00 00 00 00 06 00 00 00 00 00 E1 51 F0 EA
```

Validity `F7 FF FF 5F FB 90 80`: the cleared bits are 4 (valid duration), 24 (VO₂ max), 26 (energy), 37 (goal speed), 41–42 (running index and level), 44–47 (race predictions), 49–51 (cycling cadence, training experience). The last 4 bits are padding.

| Off | Bit | ID | Field | Bytes | Value |
|---|---|---|---|---|---|
| 0x0F | 0 | 65 | sport code | `06 00` | 6 outdoor cycling |
| 0x11 | 1 | 1 | start | `78 48 01 6B` | 1795246200 |
| 0x15 | 2 | 2 | end | `05 57 01 6B` | 1795249925 |
| 0x19 | 3 | 3 | duration | `8D 0E 00 00` | 3725 s |
| 0x1D | 4 | 4 | valid duration | `10 0E 00 00` | 3600 (**invalid**, ignore) |
| 0x21 | 5 | 5 | distance | `B6 4E 00 00` | 20150 m |
| 0x25 | 6 | 7 | total kcal | `62 02` | 610 |
| 0x27 | 7 | 6 | active kcal | `08 02` | 520 |
| 0x29 | 8 | 8 | max pace | `5F 00 00 00` | 95 s/km |
| 0x2D | 9 | 9 | min pace | `A4 01 00 00` | 420 s/km |
| 0x31 | 10 | 11 | avg speed | `33 33 A1 41` | 20.15 km/h |
| 0x35 | 11 | 12 | max speed | `CD CC 18 42` | 38.2 km/h |
| 0x39–0x3B | 12–14 | 16–18 | HR avg/max/min | `8A AB 5C` | 138 / 171 / 92 |
| 0x3C | 15 | 19 | ascent | `00 80 38 43` | 184.5 m |
| 0x40 | 16 | 20 | descent | `00 00 33 43` | 179.0 m |
| 0x44 | 17 | 21 | avg altitude | `33 33 51 42` | 52.3 m |
| 0x48 | 18 | 22 | max altitude | `9A 99 C1 42` | 96.8 m |
| 0x4C | 19 | 23 | min altitude | `00 00 F8 41` | 31.0 m |
| 0x50 | 20 | 25 | aerobic TE | `66 66 46 40` | 3.1 |
| 0x54 | 21 | 107 | TE level | `03` | 3 |
| 0x55 | 22 | 26 | anaerobic TE | `9A 99 99 3F` | 1.2 |
| 0x59 | 23 | 108 | anaerobic level | `01` | 1 |
| 0x5A | 24 | 27 | VO₂ max | `00` | invalid |
| 0x5B | 25 | 109 | VO₂ max level | `00` | 0 |
| 0x5C | 26 | 28 | energy | `00` | invalid |
| 0x5D | 27 | 29 | recovery time | `1C 00` | 28 h |
| 0x5F | 28 | 91 | HR zone method | `00` | 0 |
| 0x60–0x73 | 29–33 | 30–34 | zone s: extreme, anaerobic, aerobic, fat-burn, warm-up | | 120 / 900 / 1500 / 800 / 405 (sum 3725) |
| 0x74 | 34 | 92 | goal duration | `10 0E 00 00` | 3600 s |
| 0x78 | 35 | 93 | goal kcal | `F4 01` | 500 |
| 0x7A | 36 | 94 | goal distance | `20 4E 00 00` | 20000 m |
| 0x7E | 37 | 99 | goal speed | `00 00 00 00` | invalid |
| 0x82 | 38 | 90 | course | `00` | 0 (no course ID follows) |
| 0x83 | 39 | 110 | training load | `60 00` | 96 |
| 0x85 | 40 | 111 | load level | `02` | 2 |
| 0x86 | 41 | 112 | running index | `00 00 00 00` | invalid |
| 0x8A | 42 | 113 | running index level | `00` | invalid |
| 0x8B | 43 | 114 | training period | `00` | 0 |
| 0x8C–0x93 | 44–47 | 153, 154, 156, 155 | race predictions | zeros | invalid |
| 0x94 | 48 | 117 | Vitality | `06` | 6 |
| 0x95 / 0x97 | 49 / 50 | 115 / 116 | avg / max cycling cadence | zeros | invalid |
| 0x99 | 51 | 152 | training experience | `00` | invalid |
| 0x9A | — | — | CRC-32 | `E1 51 F0 EA` | 0xEAF051E1 |

Useful negative tests:

- Change the version byte to 5. The validity length is then 6 bytes and fields 153–156 and 152 drop out, so the length check must fail.
- Flip one payload byte. The CRC check must fail.
- Change field 90 to 255. The decoder must then expect 8 more bytes, and the length check fails.

---

## 9. Export

### 9.1 Health Connect

Write records idempotently: set `Metadata.clientRecordId` from the 7-byte file ID in hex, for example `omb-sleep-38c5006b04020c`. The device type is a watch. Times are `Instant`s from the UTC ts. Set the zone offset from the file ID tz (quarter-hours × 15 min).

**Sleep → `SleepSessionRecord`**

- start = bed time, end = wake-up time.
- One stage per segment from §2.2 or the 0x11 packet.
- title can be left empty. Health Connect has no score field.

| Our stage | Health Connect stage constant |
|---|---|
| deep (§2.1 code 2; packet code 2) | `STAGE_TYPE_DEEP` |
| light (3; packet 1) | `STAGE_TYPE_LIGHT` |
| REM (4; packet 3) | `STAGE_TYPE_REM` |
| awake (5; packet 0) | `STAGE_TYPE_AWAKE` |
| sleep trace (6) | `STAGE_TYPE_SLEEPING` |
| not asleep (0; packet 4) | `STAGE_TYPE_OUT_OF_BED`, or skip the segment |

Health Connect rules: stages must lie within the session, stages must not overlap, and the session end must be after its start. Clamp to the session and drop zero-length segments.

The sleep HR series (§2.4) goes to a `HeartRateRecord` (samples) over the sleep window. SpO₂ goes to `OxygenSaturationRecord` (one record per sample). Breathing rate from packet 0x0A can go to `RespiratoryRateRecord`.

**Workout → `ExerciseSessionRecord`**

- start/end = fields 1/2.
- title and exercise type from the sport code (§3.4). OpenMemeBand's code-to-exercise-type table lives with its sport names ([sport-types-and-hr-zones.md](sport-types-and-hr-zones.md) §3); codes with no matching type use `EXERCISE_TYPE_OTHER_WORKOUT`.
- `exerciseRoute` from the GPS file, only for sports that have a route: one location per valid point with time, latitude, longitude, altitude (v3) and horizontal accuracy (v2+).
- Writing a route needs the extra `WRITE_EXERCISE_ROUTE` permission. Without it, write the session without the route.
- Pauses go in as `ExerciseSegment`s of type pause, laps as `ExerciseLap`s with their distance (§4.1). Both are clamped to the session, and neither may overlap its own kind.
- A route point without an altitude takes the one from the details record at the same second, if there is one.

Companion records over the same interval:

| Record | From |
|---|---|
| `HeartRateRecord` | per-second HR in the details |
| `SpeedRecord` | per-second speed in the details, or 10-second averages of their distance. Only sports where distance means something. |
| `StepsCadenceRecord` | details cadence, families 3, 11 and 22 |
| `CyclingPedalingCadenceRecord` | details cadence, cycling sports |
| `ElevationGainedRecord` | field 19, only if non-zero |
| `Vo2MaxRecord` | field 27, when valid |

- A series is split into records of at most 1,800 samples, and each insert is kept to about 20,000 samples, because Health Connect limits both.
- `SpeedRecord` and `ElevationGainedRecord` need their own write permissions. Step cadence is covered by the steps permission, cycling cadence by the exercise one.
- The workout's steps, distance and calories are not written again: they are already in the daily 15-minute buckets.
- Power is stored and shown, not exported.

### 9.2 GPX 1.1 (route plus HR)

Write one `trk` per workout and one `trkseg` per details segment (so pauses break the line), with one `trkpt` per GPS point:

| Element | Source |
|---|---|
| `metadata/time` | field 1 start, ISO-8601 UTC with "Z" |
| `trk/name` | sport name and local date |
| `trk/type` | sport name (free text) |
| `trkpt@lat`, `trkpt@lon` | GPS latitude, longitude. Print 6–7 decimals and take care to **swap** them: the file stores longitude first. |
| `trkpt/ele` | GPS altitude (v3). Otherwise the details-derived altitude, if non-zero. |
| `trkpt/time` | point ts, ISO-8601 UTC |
| `trkpt/extensions/gpxtpx:TrackPointExtension/gpxtpx:hr` | HR from the details record at the same second |
| `.../gpxtpx:cad` | cadence (steps/min for running, rpm for cycling) |

TrackPointExtension v1 namespace: `http://www.garmin.com/xmlschemas/TrackPointExtension/v1`. Skip (0, 0) points.

### 9.3 TCX (summary plus per-second data, also indoor)

Namespace `http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2`.

| TCX element | Source |
|---|---|
| `Activity@Sport` | `Running` for running sports, `Biking` for cycling sports, otherwise `Other` |
| `Activity/Id` | start time, ISO-8601 UTC |
| `Lap@StartTime` | segment start (one Lap per segment, or one Lap for the whole workout) |
| `Lap/TotalTimeSeconds` | field 3 (or segment duration) |
| `Lap/DistanceMeters` | field 5 (or segment distance) |
| `Lap/Calories` | field 7 (total kcal) |
| `Lap/AverageHeartRateBpm/Value`, `MaximumHeartRateBpm/Value` | fields 16, 17 |
| `Lap/Intensity`, `Lap/TriggerMethod` | `Active`, `Manual` |
| `Trackpoint/Time` | details record time (one per second) |
| `Trackpoint/Position/LatitudeDegrees`, `LongitudeDegrees` | GPS point at the same second, if any |
| `Trackpoint/AltitudeMeters` | GPS or details altitude |
| `Trackpoint/DistanceMeters` | cumulative details distance |
| `Trackpoint/HeartRateBpm/Value` | details HR (omit when 0 or 0xFF) |
| `Trackpoint/Cadence` | cycling rpm (running cadence belongs in the `ns3:RunCadence` extension, or leave it out) |

TCX works for indoor workouts with no GPS (HR and distance only). Prefer it to GPX when there is no route.

---

## Open questions about the band

1. Does the Band 10 ever send a night-sleep (subtype 3) or nap (subtype 2) file, for example on other firmware or with other sleep settings?
2. All-day sleep: the v5 header fields (efficiency, time to fall asleep, time in bed, bed times) on a real night, and the v6 HRV summary on a real Band 11 file.
3. The meaning of the type 0x10 flags byte, packet type 0x0B, and sleep state 6 ("sleep trace") in practice.
4. Details files: what the validity hint bits 0–2 mean. Real files in the newest versions: OutdoorStep v9, OutdoorNoStep v6–7, IndoorRun v10, FreeTraining v5–6, GPS v4–5.
5. GPS v2 speed/source word: the source values, and whether speed is really ×0.1 m/s.
6. Whether the band uses an 8/26 reply (Health.21).
7. Health.24 (8/29 reply): which layout the Band 10 uses, and the pause/resume order in it.
8. 8/50 fields beyond 1–4 on a Band 10 running workout.
9. Does the Band 10 accept an 8/30 OK before the first fix? How long does it keep repeating 8/30 on firmware 3.x?
10. Units of race predictions (153–156) and recovery time (29).
