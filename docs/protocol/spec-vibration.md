# Vibration patterns (Band 10)

**Confirmed on a Band 10** (fw 3.2.7, 2026-12-01): the capability bit (§1), the 2/46 answer (§2.1, §9) and playing segments with 2/59 (§2.5). Everything else is **not yet confirmed on hardware**.

Notation: `2/46` = `Command.type 2`, `subtype 46`. `System.N` = field N of `Command.4`. P→B phone to band, B→P band to phone.

---

## 0. Summary

| Question | Answer |
|---|---|
| Vibration chosen **per notification / per app**? | **No.** The band stores one vibration choice per *event category* (call, notification, alarm, task, event, goal, standing…). Stored patterns can be assigned to a category, never to an app. No field carries a package name. |
| User-defined on/off patterns stored on the band, referenced by id? | **Yes.** Create 2/58, rename 2/60, delete 2/61, list 2/46, assign to a category 2/47, play without storing 2/59. Up to 50 patterns. |
| A per-notification pattern field in 7/0? | **No** known field of 7/0 selects a vibration (§6). |
| Per-call / per-contact vibration? | **No.** Calls use the single call category (1). The phonebook message has only name and number. |

So the Band 10 cannot do per-app or per-contact vibration by itself. Anything per-app has to be done by the phone at send time (§7).

---

## 1. Commands (type 2, System)

| Cmd | Dir | System field | Purpose |
|---|---|---|---|
| 2/46 | P→B empty; B→P answer | 38 `VibrationPatterns` | Read the category → pattern mapping and the list of stored patterns. Confirmed on a Band 10. |
| 2/47 | P→B | 39 `VibrationAssignment` | Assign a pattern id to one category; id 0 = band default |
| 2/58 | P→B | 40 `VibrationPattern` | Create (store) a pattern |
| 2/59 | P→B | 41 `VibrationPlay` | Play segments on the band now, nothing stored. Confirmed on a Band 10. |
| 2/60 | P→B | 40 `VibrationPattern` (id + name only) | Rename a stored pattern |
| 2/61 | P→B | 42 `VibrationRemove` | Delete stored patterns by id |

Replies:
- 2/46: the answer carries System.38.
- 2/58 and 2/61: expect `Command.100` status and System.43 `VibrationAck` (§2.7). Which subtypes carry System.43 is not confirmed.
- After an add or remove, the band may send a partial System.38 without the category mapping. Ignore a System.38 with no category entries.
- 2/59: a test Band 10 sent **no reply** at all.
- 2/47 and 2/60: whether the band answers with a body is not known.

**Capability bit.** The band supports vibration patterns when the login capability word (DeviceConfirm field 2, [pairing-and-auth.md](pairing-and-auth.md) §1) has bit `0x800`. A test Band 10 reports `0xf7efff3f`, which has it set. OpenMemeBand names it `BandCapabilities.VIBRATE_MODE`.

---

## 2. Messages

### 2.1 `VibrationPatterns` (System.38, answer to 2/46)

| # | Type | Meaning |
|---|---|---|
| 1 | repeated `VibrationAssignment` | One entry per category: which pattern id it uses |
| 2 | uint32 | Max number of stored patterns (50 on a test Band 10). Assume 50 when absent. |
| 3 | repeated `VibrationPattern` | Stored patterns: id, name, type. **No segments** (see below) |
| 4 | uint32 | Unknown. A test Band 10 sent 2. |

The band does not send the segments of stored patterns back. So a phone **cannot read back what a pattern feels like**; it must keep its own copy of patterns it created.

### 2.2 `VibrationAssignment` (System.39; also the entries of 2.1 field 1 and 2.5 field 2)

| # | Type | Meaning |
|---|---|---|
| 1 | enum (varint) | Category, see §3. Valid values 0–8. |
| 2 | uint32 | Pattern id; 0 = the band's default |
| 3 | uint32 | Unknown. A test Band 10 sent it for categories 1, 3 and 4 (values 12, 48 and 3). Keep it if you echo an entry back; don't set it yourself. |

Always write fields 1 and 2, even when 0.

### 2.3 `VibrationPattern` (System.40, for 2/58 and 2/60; entries of 2.1 field 3)

| # | Type | Meaning |
|---|---|---|
| 1 | uint32 | Pattern id, chosen by the **phone**. A create without an id is dropped. |
| 2 | string | Name shown on the band, e.g. "New vibration" |
| 3 | repeated `Segment` | The pattern. Sent only on create |
| 4 | enum (varint) | A category (§3): the category this pattern is meant for |

Creating a pattern with field 4 set may also assign it to that category. Not confirmed; send an explicit 2/47 after creating anyway.

Id choice: any id not already in 2.1 field 3 and not 250–255 should be safe, e.g. (largest id in use below 250) + 1, starting at 1. The upper bound is not known.

### 2.4 `Segment` (inside 2.3 field 3 and 2.5 field 1)

| # | Type | Meaning |
|---|---|---|
| 1 | bool (varint) | Motor on (true) or pause (false) |
| 2 | uint32 | Duration in ms |
| 3 | uint32 | Strength. Meaning not known: it may be a level (0–2) or a percentage (1–100). Omit it. |

Segments alternate on, off, on, off… starting with on.

### 2.5 `VibrationPlay` (System.41, 2/59)

| # | Type | Meaning |
|---|---|---|
| 1 | repeated `Segment` | Played immediately, not stored. Confirmed on a Band 10. |
| 2 | `VibrationAssignment` | Exists in the schema; might mean "play stored pattern N". Not confirmed. |

### 2.6 `VibrationRemove` (System.42, 2/61)

`1 repeated uint32` pattern ids, written unpacked (the band should accept packed too). Send one id at a time.

Never delete 250–255 (reserved for built-in patterns, §4) or an id still assigned to a category. What the band does if you try is not known.

### 2.7 `VibrationAck` (System.43)

`1 enum`: 0 OK, 1 limit reached, 2 id doesn't exist.

---

## 3. Categories (`VibrationAssignment.1`, `VibrationPattern.4`)

| Value | Category | Listed by a test Band 10 |
|---|---|---|
| 0 | none | no |
| 1 | Incoming call | yes |
| 2 | Task / to-do reminder | yes |
| 3 | Alarm | yes |
| 4 | App notification | yes |
| 5 | Standing (sedentary) reminder | yes |
| 6 | SMS / messages | no |
| 7 | Goal reached | yes |
| 8 | Event / calendar | yes |

The numbers are confirmed; the names for 3, 5 and 7 are less certain. The band answers 2/46 with the categories it supports, so build the UI from that answer, not from this table.

How the band would decide that a 7/0 notification is "SMS" (6) rather than "notification" (4) is not known; probably by package name. The test Band 10 doesn't list category 6 at all.

---

## 4. Limits and built-ins

| Item | Value | Status |
|---|---|---|
| Stored patterns | 50 (from 2.1 field 2) | Confirmed on a Band 10 |
| Segments per pattern | ≤ 50 suggested | Not yet confirmed |
| Segment duration | ≤ 5000 ms suggested. 80 ms and 120 ms segments play fine, so no 100 ms grid applies to 2/59. | Short segments confirmed on a Band 10 |
| Total pattern length | ≤ 10 s suggested. Long vibrations cost battery. | Not yet confirmed |
| Built-in patterns | Some firmware may list built-ins with ids 250–255 (Good day, Beeper, Toybox, Iced latte, Jump, Wave). The test Band 10 (fw 3.2.7) listed none. | Not yet confirmed |
| Default | pattern id 0 in an assignment | |

---

## 5. Typical client flow

1. Opening a vibration screen sends 2/46 and keeps the answer's assignments and pattern list (ids and names only).
2. Picking a pattern for a category sends 2/47 `{1: category, 2: id}`; "Default" sends `{1: category, 2: 0}`.
3. An editor records taps as alternating on/off durations. "Play" sends 2/59 with those segments. "Add" sends 2/58 `{1: new id, 2: name, 3: segments, 4: category}`, then assigns the new pattern with 2/47.
4. Rename sends 2/60 `{1: id, 2: new name}`. Delete sends 2/61 `{1: id}`.
5. Leave out the strength field and 2/59 field 2.

---

## 6. 7/0 has no vibration field; calls and contacts

The 7/0 `Notification3` fields are listed in [spec-notifications-calls-find.md](spec-notifications-calls-find.md) §1.3. The remaining field numbers are not yet confirmed on hardware:

| # | Type | Meaning |
|---|---|---|
| 8 | enum 0–3 | Call type. 0 for notifications; a bool `true` (1) works for an incoming call. |
| 9 | string | Unknown; send `""` |
| 10 | string | Unknown |
| 14, 15 | messages | Rich, updatable notifications (titles, images, an `updatable` flag and a sequence number) |

None of them is a vibration, pattern id or category.

Calls: an incoming call is a 7/0 with field 8 set, and the band rings with the call category (1) pattern. Phonebook `ContactInfo` is `{1 name, 2 number}` only ([spec-calendar-contacts.md](spec-calendar-contacts.md) §2). So there is **no per-contact vibration on the band**.

---

## 7. Per-app vibration from the phone

The band's own setting is global per category. The only way to get a per-app (or per-contact) feel is for the phone to act at send time.

| # | How | Per-app? | Costs and risks |
|---|---|---|---|
| A | **Swap the global pattern**: before each 7/0 from app X, send 2/47 `{4, X's pattern id}` (patterns created once with 2/58), then the notification | Feels per-app, but it rewrites the band's **global** notification vibration each time | A settings write per notification. Back-to-back notifications from different apps race (the band may vibrate before the 2/47 lands). If the phone stops mid-swap, the band keeps the last app's pattern. |
| B | **Play from the phone**: send the 7/0, then 2/59 with app X's segments. Optionally set category 4 once to a very short pattern, so the band's own buzz is a light tick | Yes, per app and per contact (for calls, repeat 2/59 while ringing) | Nothing persistent changes per notification. Every notification costs one more command. Ordering against the band's own buzz depends on timing. |
| C | 2/59 with field 2 = `{category, stored id}` to play a stored pattern by id | Would make B cheaper | Not confirmed that it does anything. |
| D | Map some apps to the SMS category (6) | Two groups at most | Depends on how the band picks category 6 (§3); the Band 10 doesn't list it. Not recommended. |

**Tried on a Band 10 (B):** a notification followed by 2/59 felt like two separate vibrations. OpenMemeBand doesn't build per-app vibration; the band's own per-category settings are enough.

---

## 8. Safe order to try things on a band

1. **Read only:** send 2/46 on connect and log the category numbers, pattern ids, field 2 and field 4. No risk.
2. **Play:** 2/59 with a short pattern `[on 200, off 200, on 200]`, no strength field. Stores nothing.
3. **Play by id** (C): 2/59 with only field 2 `{4, id}`. Stores nothing.
4. Only then any write: 2/58 with a fresh id (not in the 2/46 list, not 250–255), no strength; read 2/46 again to see it. Send 2/47 only after saving the category's current id from step 1, so it can be put back exactly. Never send 2/61 for ids you didn't create.

Keep unknown fields of the 2/46 answer (2.1 field 4, 2.2 field 3) if you ever echo an entry back.

OpenMemeBand encodes only 2/46 and 2/59 (`protocol/features/Vibration.kt`). Assignment, create, rename and delete change band settings and are left out.

## 9. Open questions for the band

- Does 2/59 play while a notification is on screen, and does it interrupt the band's own buzz?
- Does 2/59 field 2 play a stored pattern?
- How does the band choose category 6 (SMS) vs 4?
- What do 2.1 field 4 and 2.2 field 3 mean?

**Result on a test Band 10 (2026-12-01):**
- 2/46 answered: 7 categories (1, 2, 3, 4, 5, 7, 8), all on the band default (pattern 0), 0 stored patterns of max 50, no built-ins; field 4 = 2; categories 1, 3 and 4 carry field 3 (12, 48, 3).
- 2/59 played every test pattern (80 ms; 120/120/120 ms; 600 ms; a 5 s 3-short-3-long-3-short), but the band sent no reply to any of them.
