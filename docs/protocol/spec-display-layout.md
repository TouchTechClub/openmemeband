# Always-on display, app layout, app list, workout list, button shortcut

All five features are `Command{type 2}` (System) and carry their body in `Command.4` (System). `System` is a oneof whose case number equals the field number.

OpenMemeBand's code: `protocol/.../features/BandLayout.kt` and the `SettingKind` entries `ALWAYS_ON_DISPLAY`, `APP_MENU` and `WORKOUT_LIST`.

| Feature | Read | Write | System field | Band 10 |
|---|---|---|---|---|
| Always-on display | 2/65 | 2/66 | 11 | Read refused (§1) |
| App layout (list / icons) | 2/31 | 2/41 | 18 | Write acked, no effect (§2) |
| App list order | 2/29 | 2/30 | 10 | Confirmed on a Band 10 |
| Workout list | 2/39 | 2/40 | 14 | Confirmed on a Band 10 |
| Button shortcut | 2/35 (current), 2/38 (choices) | 2/32 | 12 (current/set), 13 (choices) | Not used (§5) |

The band answers a write with an echo of the type and subtype (OpenMemeBand's `Incoming.Ack`). Read the setting again afterwards to see what the band kept.

## 1. Always-on display (System.11)

2/65 with no body reads the setting. The reply carries System.11. 2/66 with System.11 writes it.

System.11:

| Field | Type | Meaning |
|---|---|---|
| 1 | enum 0..3 | Mode: 1 = Scheduled, 2 = Off, 3 = Smart (off while asleep or not worn). 0 is valid on the wire; its meaning is unknown (perhaps "always on") |
| 2 | HourMinute | Start: `{1 hour, 2 minute}`, both always written. Fields 3 and 4 are optional uint32s of unknown meaning |
| 3 | HourMinute | End |
| 4, 5 | uint32 | Unknown. Written only when non-zero |

- The same message at System.11 is also used by do-not-disturb sync (2/23). It is a generic "mode + time window" message.
- **Window.** OpenMemeBand keeps a scheduled window at least one hour long: if start → end is under an hour, it moves the other end (end = start + 1 h, or start = end − 1 h). The window may cross midnight.
- **Capability bit.** Bit `0x10000` of the capability word marks always-on display support. The word comes in the login confirmation: account field 33 holds `1` ok, `2` capability, `3` capability v2 (see [pairing-and-auth.md](pairing-and-auth.md)). When the bit is clear, don't send 2/65. A set bit doesn't prove support (below, and [spec-band-settings-extra.md](spec-band-settings-extra.md) §8).
- **Writes.** Start from the bytes the band sent, then patch field 1, 2 or 3 only if it changed. Keep fields 3/4 inside the times, and fields 4/5, as they came.

**On the Band 10 (firmware 3.2.7):** the capability word has the AOD bit set, but the band answers 2/65 with status 1 (refused). Its always-on display is set on the band itself. No other command for it is known. OpenMemeBand hides the setting once the band refuses it (remembered per band).

There are no other always-on display options (style or brightness) in this message. A face's own AOD look is part of the face file ([spec-face-rpk-formats.md](spec-face-rpk-formats.md)).

## 2. App layout (System.18)

2/31 reads System.18. 2/41 writes it, with field 1 only.

| Field | Type | Meaning |
|---|---|---|
| 1 | enum {1, 2, 4} | 1 = List, 2 = Icons (grid), 4 = Icons and text |
| 2 | uint32 | In the reply: non-zero means "Icons and text" is offered. It may be a bitmask; not yet confirmed |

**On the Band 10 (firmware 3.2.7):** the band acknowledged 2/41, but its app list didn't change. OpenMemeBand removed this setting in 0.0.17. The layout above is kept for reference.

## 3. App list order (System.10)

2/29 reads the list. 2/30 writes it. Confirmed on a Band 10.

System.10 holds repeated field 1, a DisplayItem:

| Field | Type | Meaning |
|---|---|---|
| 1 | string | ID (`code`) |
| 2 | string | Display name, localised by the band |
| 3 | bool | Hidden |
| 4 | bool | "Persist": always shown, can't be hidden |
| 5 | bool | "canMore": may go in the "rarely used" folder |
| 6 | bool | "inMore": is in the "rarely used" folder |

- The folder exists when any item has field 5.
- **Write order:** the main list, then the rarely-used items, then the hidden items.
- Write every item back exactly as it was read, each once, changing only fields 3 and 6:
  - moving an item into Hidden sets 3 = true and 6 = false;
  - moving it out of Hidden sets 3 = false, and 6 to whichever section it lands in;
  - an item without field 5 can't go into the folder; without a folder, field 6 is never touched.
- An item that didn't move keeps its bytes. Non-item fields of the list stay in their original position.
- Any item that isn't "persist" may be offered for hiding. Read the list back after a write to see what the band kept.

## 4. Workout list (System.14)

2/39 reads the list. 2/40 writes it. Confirmed on a Band 10.

System.14 holds repeated field 1 (an item) and field 2:

| Field | Type | Meaning |
|---|---|---|
| item 1 | enum | Sport code: the same codes as workout summaries (see [sport-types-and-hr-zones.md](sport-types-and-hr-zones.md)). Category = code / 100 |
| item 2 | bool | Shown in the band's Workout app |
| list 2 | enum (sport codes) | Unknown. 1 when seen |

- Write the shown items first, in the user's order, then the hidden ones by code.
- **Limits OpenMemeBand applies:** at least 1 item shown, sport code 0 always shown, and at most 30 shown. The Band 10's own limits are not yet confirmed. If the band already shows more than 30, keep its count as the limit.
- OpenMemeBand writes every item the band sent. Only item field 2 changes, and only when the state changed. List field 2 and unknown fields are written back unchanged, and the Band 10 accepts that.

## 5. Button shortcut: not used on the Band 10

The protocol, for the record:
- 2/35 reads the current shortcut: System.12 `{1 type, 2 subtype}`.
- 2/38 lists the choices: System.13, a repeated System.12.
- 2/32 sets it: System.12.
- Type 3 carries a sport code in the subtype.

The shortcut is what a physical Down button does, on watches that have one. The Band 10 has no physical button, so OpenMemeBand doesn't offer it. Whether a Band 10 answers 2/35 at all is not yet confirmed.

## 5a. Raise to wake (2/24) and sleep mode (17/8) on the Band 10

The Band 10 (firmware 3.2.7) has never answered either read. Both settings are probably absent on this model. OpenMemeBand hides a setting the band has never answered (remembered per band), and reads it once more on each connection so it can come back.
