# World clocks, reminders and the 17/21 request (Band 10)

This extends [spec-weather-music-schedule.md](spec-weather-music-schedule.md) (Schedule, type 17, `Command.19`). Where the two disagree, this file is newer.

Notation is the same as there. `17/N` means Command type 17, subtype N, and `Schedule.N` means field N of the Schedule body (`Command.19`). The Schedule body is a oneof, so send exactly one field.

Items marked **Not yet confirmed on hardware** still need a capture from a Band 10.

---

## 0. Summary

| Topic | Finding |
|---|---|
| World clocks | **17/10** gets the list. **17/11 adds** cities: the body carries only the new codes, not the whole list. **17/13 deletes** codes. Add and delete replies carry `Schedule.13` status: 0 = OK, 1 = add failed, 2 = list full. Only Xiaomi city codes go on the wire, never time zones or offsets |
| City codes | Strings `C1`–`C325`, with gaps: 317 codes. OpenMemeBand's table is [`app/src/main/assets/worldclock_cities.tsv`](../../app/src/main/assets/worldclock_cities.tsv) |
| Max clocks | 20 is a safe limit. The band answers status 2 when it is full |
| Reminders | **17/14** gets the list (the reply includes the max). **17/15** creates, **17/17** edits, **17/18** deletes. The create reply carries the new ID in `Schedule.4`. Date and time are **UTC** wall-clock values |
| Max reminders | The band sends it in the 17/14 reply (`Schedule.10.2`). Use 50 when the field is missing |
| **17/21** | Band→phone, empty body: "send me your Notes to-do list". **No reply is required.** Consume it silently |

---

## 1. Schedule body: corrections and additions

These are only the fields this file touches. The full table is in [spec-weather-music-schedule.md](spec-weather-music-schedule.md).

| # | Type | Meaning |
|---|---|---|
| 4 | u32 | **ackId.** The ID the band assigns on a successful reminder (or alarm) create |
| 8 | u32 | **Error code.** Present when a create reply has no field 4. Treat a missing field 8 as 1. The value meanings are not yet known |
| 10 | Reminders | 17/14 reply. Also the **17/19** to-do push (§4) |
| 11 | WorldClocks `{1 repeated string code}` | 17/10 reply, 17/11 add, **17/13 delete** |
| 12 | string | Unknown use |
| 13 | u32 | **World-clock status** in the 17/11 and 17/13 replies (§2.3) |
| 14 | ReminderDetails | 17/15 create |
| 15 | ReminderInfo | 17/17 edit |
| 17 | `{1 repeated u32 id}` | 17/18 delete |
| 18 | **ReminderMark** | **17/20**: a to-do ticked on the band, or by the phone (§4) |

---

## 2. World clocks

### 2.1 Commands

| Sub | Dir | Body | Reply | Notes |
|---|---|---|---|---|
| 10 | P→B | none | `Schedule.11 {codes}` in the band's display order | Show codes missing from your city table as the bare code, so they can still be deleted |
| 11 | P→B | `Schedule.11 {only the codes being added}` | `Schedule.13` status | Several codes may go in one add |
| 13 | P→B | `Schedule.11 {codes to remove}` | `Schedule.13` status | |

**17/11 is "add", not "set the full list".** If the phone resends codes the band already has, the band will probably reject them (status 1) or show duplicates (not yet confirmed on hardware). Always diff against a fresh 17/10 reply.

There is **no reorder command**. The order is the band's own.

### 2.2 What goes on the wire

Only the code string, for example `C173`. The phone sends no time zone ID, offset, DST flag or name. So the band firmware carries its own code → zone table and draws the city name and local time itself. Whatever UTC offset rules the firmware has are the ones that apply.

### 2.3 Status values (`Schedule.13`)

| Value | Meaning |
|---|---|
| 0 | Success |
| 1 | Couldn't add the clock |
| 2 | **The list is full.** Read the list again with 17/10 |
| other | Failure |
| missing | Treat as failure |

### 2.4 Limits

- **Max count:** cap the phone's add button at **20** clocks. The Band 10's own cap is not yet confirmed. Trust status 2 over the constant.
- **Duplicates:** don't offer a city that is already listed.
- **Empty list:** 17/10 with an empty or missing field 11 means no clocks.

### 2.5 City codes

Each city is a code string `C<number>`. The codes run `C1`–`C325`. `C18, C24, C121, C158, C196, C298, C320, C324` don't exist, which leaves 317 codes. They map to 228 distinct IANA zone IDs.

OpenMemeBand's table, `app/src/main/assets/worldclock_cities.tsv`, gives each code its zone ID and an English city name (§6). The phone uses it to show names and to compute a "+N hours" label from the zone ID. The band itself only ever sees the code.

Things to know about the table:
- **Duplicate names.** Some cities appear twice under different codes: Kingston (`C64` Jamaica; `C299`, also America/Jamaica), Phoenix (`C82`, `C297`), Reykjavik (`C141`, `C301`), Sofia (`C190`, `C304`) and Taipei (`C133`, `C316`). A UI can add the country to tell them apart.
- **Legacy zone aliases.** Several zone IDs are old aliases: `Asia/Calcutta`, `America/Buenos_Aires`, `America/Louisville`, `Asia/Rangoon`, `Canada/Newfoundland`, `Canada/Saskatchewan`, `Australia/NSW`, `Australia/Queensland`, `Australia/Victoria`, `Chile/EasterIsland` and `Antarctica/South_Pole`. Android's `java.time.ZoneId` and `java.util.TimeZone` accept them. To show a canonical name, normalise with `ZoneId.of(id).normalized()` or the tzdb alias table.
- **`C206` Kiritimati → `Australia/Kiritimati` is not a valid zone ID.** The real zone is `Pacific/Kiritimati`, and `TimeZone.getTimeZone` would quietly return GMT. The TSV keeps the value as listed; **map it to `Pacific/Kiritimati` when loading.**
- The phone's own zone has no special code. To pre-select "my city", pick the first row whose zone matches.

---

## 3. Reminders (event reminders)

On a band with the to-do capability bit (`0x20000`), reminders and to-dos are one list, shown as **Tasks**. See [spec-sos-todo-cycle.md](spec-sos-todo-cycle.md) §2 for the to-do fields, the done state and how edits keep them.

### 3.1 Commands

| Sub | Dir | Body | Reply | Notes |
|---|---|---|---|---|
| 14 | P→B | none | `Schedule.10` Reminders | List all reminders and read the max |
| 15 | P→B | `Schedule.14` ReminderDetails | Success: `Schedule.4` = **new ID**. Failure: no field 4, and `Schedule.8` holds an error code | The band assigns the ID |
| 17 | P→B | `Schedule.15` ReminderInfo `{1 id, 2 details}` | Not needed | Edit by ID. The whole details message is replaced |
| 18 | P→B | `Schedule.17 {1 repeated u32 id}` | Not needed | Delete one or more |

**Reminders** (`Schedule.10`): `1 repeated ReminderInfo`, `2 maxReminders u32` (50 when seen).

**ReminderInfo:** `1 id u32` (written even when 0), `2 ReminderDetails`.

### 3.2 ReminderDetails

| # | Field | Type | Meaning |
|---|---|---|---|
| 1 | date | Date `{1 year, 2 month 1–12, 3 day}`. Always write all three | **UTC** date of the first occurrence (§3.3) |
| 2 | time | Time `{1 hour, 2 minute, 3 second, 4 ms}`. Always write hour and minute; second and ms only when non-zero | **UTC** time of day |
| 3 | repeatMode | enum, always written | §3.4 |
| 4 | repeatFlags | u32, written when non-zero (always, in practice) | Weekday bitmask, **bit 0 = Mon … bit 6 = Sun**. See §3.4 |
| 5 | title | string, written when non-empty | Keep it to **25** characters. To-dos allow 30 |
| 6 | truncated | bool | To-dos only: true when the title was cut to 30 characters |
| 7 | source | u32 | To-do source: **1 = MIUI / Xiaomi Notes, 2 = the companion app, 3 = Xiao AI**. 0 or absent = plain event reminder |
| 8 | status | u32 | To-do state: **1 = not done, 2 = done** |
| 9 | lastModified | u64 | To-do last-modified time, Unix **seconds**. Decides which side wins a merge |
| 10 | subTodos | repeated SubTodo | Checklist items, see below |

**SubTodo:** `1 index u32` (0-based), `2 status u32` (1 = not done, 2 = done), `3 text string` (max 30 characters), `4 truncated bool`.

A plain reminder needs only fields 1–5. Fields 6–10 belong to to-dos.

### 3.3 Date and time are UTC

Fields 1 and 2 hold the **UTC wall-clock** of the reminder's instant. Encode as `Instant → ZoneOffset.UTC → (Y, M, D, h, m)`. When reading the list back, parse the fields as a UTC date-time and convert to local time.

The weekday bit for field 4 also comes from this UTC calendar. For a weekly reminder close to midnight, the bit is the **UTC weekday**, not the local one. Compute the bitmask from the same UTC date you put into field 1.

### 3.4 Repeat modes (field 3)

The band accepts exactly these values:

| Value | Meaning | Used by |
|---|---|---|
| 0 | Once | Event reminders, to-dos |
| 1 | Daily | Event reminders, to-dos |
| 2 | Workdays (statutory holiday calendar, see [spec-weather-music-schedule.md](spec-weather-music-schedule.md)) | Notes to-dos only |
| 3 | Days off (holiday calendar) | Notes to-dos only |
| 4 | Mon–Fri | Notes to-dos only |
| 5 | **Weekly on the days in field 4** | Event reminders (default), to-dos ("custom") |
| 6 | Weekly on the start date's weekday | To-dos ("weekly") |
| 7 | Monthly on the start date's day of month | Event reminders, to-dos |
| 8 | Yearly on the start date | Event reminders, to-dos |
| 15 | **No reminder time** (a to-do without an alarm). Date and time are sent as zeros | To-dos |

- For an event reminder, offer **0, 1, 5, 7 and 8**.
- Always fill field 4. For modes other than 5, it is just the start date's weekday bit (so Sunday-only shows as 64).
- Field 4 is a **bitmask**, never a 1–7 weekday number.
- For a weekly reminder on several days, move the start date to the first chosen day. A start date that isn't one of the chosen days would otherwise need a separate one-off reminder.

### 3.5 Limits and IDs

- The max count comes from the 17/14 reply. Disable "add" when the list reaches it. The failure code a full band returns on 17/15 is not yet confirmed.
- IDs are assigned by the band. Read them from the create reply's `Schedule.4`, or re-read with 17/14. Never invent IDs.
- Keep titles to **25** characters. What the Band 10 does with longer titles is not yet confirmed.

---

## 4. Notes to-do sync: 17/19, 17/20 and 17/21

The band sends these type-17 packets on its own:

| Sub | Dir | Body | Meaning |
|---|---|---|---|
| 7 | B→P | `Schedule.7 {1 year}` | Holiday calendar request (see [spec-weather-music-schedule.md](spec-weather-music-schedule.md)) |
| 16 | B→P | `Schedule.16` | Alarm ring and dismiss (see [spec-weather-music-schedule.md](spec-weather-music-schedule.md)) |
| **20** | B→P | `Schedule.18` ReminderMark | The user marked a to-do done or not done on the band. **No reply** |
| **21** | B→P | **none** | The band asks for the phone's MIUI / Xiaomi Notes to-do list. **No reply is required** |

**ReminderMark** (`Schedule.18`): `1 id u32`, `2 u32` (the source; written only if non-zero), `3 status u32` (2 = done), `4 u64` time (probably Unix seconds; not yet confirmed), `5 repeated SubTodo`.

**17/21.** The band sends it on connect. A phone that syncs Xiaomi Notes to-dos answers indirectly:
1. it reads the band list with 17/14;
2. it pushes **17/19** with `Schedule.10 {1 repeated ReminderInfo}`: up to **20** to-dos, with fields 1–10 and source = 1, and no max field.

An empty `Schedule.10 {}` in 17/19 means "Notes sync is off". A phone without Notes sync sends nothing at all, so the band copes with silence.

Whether 17/19 replaces only the source = 1 entries or the band's whole reminder list is not yet confirmed. **Don't send 17/19.**

---

## 5. Minimal implementation

Model it on alarms (`protocol/.../features/Alarms.kt` plus `features/BandAlarms.kt`).

**Protocol module, `Schedule` additions:**

| Function | Wire |
|---|---|
| `worldClocksRequest()` | 17/10, no body |
| `addWorldClocks(codes)` | 17/11, `Schedule.11 {1: code…}` (new codes only) |
| `deleteWorldClocks(codes)` | 17/13, `Schedule.11 {1: code…}` |
| `parseWorldClocks(schedule)` | `Schedule.11.1` → list of codes |
| `worldClockStatus(schedule)` | `Schedule.13`, or null |
| `remindersRequest()` | 17/14 |
| `createReminder(r)` | 17/15, `Schedule.14` with fields 1–5 |
| `editReminder(id, r)` | 17/17, `Schedule.15 {1 id, 2 details}` |
| `deleteReminders(ids)` | 17/18, `Schedule.17 {1: id…}` |
| `parseReminders(schedule)` | `Schedule.10` → (list, max); keep fields 6–10 if present |
| `createAck(schedule)` | `Schedule.4`, otherwise the error in `Schedule.8` |

**App:**

1. **City table.** Load `assets/worldclock_cities.tsv` once into a `Map<code, City(zone, name)>`. Patch `C206` to `Pacific/Kiritimati`. Show band clocks whose codes are not in the table as the bare code; don't drop them, so a delete still works.
2. **World clocks screen.** Read with 17/10 on open. "Add" opens a searchable city list without cities already shown, sends 17/11 with that one code, and re-reads on status 0. Delete sends 17/13 and then re-reads. Status 2 means "full", and status 1 or other means "couldn't add". Cap the add button at 20. No reordering.
3. **Reminders.** Read with 17/14 on connect and on open, and store the max. Create, edit and delete as above, then re-read. Encode date and time from the local `ZonedDateTime` converted to UTC (§3.3). Offer repeat **Once / Daily / Weekly (days) / Monthly / Yearly** → 0 / 1 / 5 / 7 / 8. Always set field 4. Limit titles to 25 characters. Show a band reminder with another mode (2, 3, 4, 6, 15) as read-only, or as "Other".
4. **17/20 and 17/21.** Mark them as handled and **send nothing**. Don't send 17/19.

**Still to capture on a Band 10:**
- the band's real world-clock cap, and what status it returns when a code is already present;
- the 17/14 max value;
- the 17/15 error code when the list is full;
- whether a title of 26 characters or more is truncated or rejected;
- whether the band shows names in its own language for every code in the table.

---

## 6. `worldclock_cities.tsv`

- UTF-8, tab-separated, header `code	iana_zone	english_name`, one row per city, 317 rows.
- Rows are sorted by English name (case-insensitive), with ties broken by numeric code.
- Zone IDs are kept as listed, including the legacy aliases and the invalid `Australia/Kiritimati` (§2.5).
- There is no country column.
