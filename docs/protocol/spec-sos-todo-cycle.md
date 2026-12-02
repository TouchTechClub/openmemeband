# Emergency SOS, tasks and cycle tracking (Band 10)

Three features where the phone keeps data on the band.

Notation is as in [spec-weather-music-schedule.md](spec-weather-music-schedule.md): `21/0` means Command type 21, subtype 0. `Phonebook.N` is field N of `Command.23`, `Schedule.N` of `Command.19`, `Fitness.N` of `Command.10`. P→B is phone to band, B→P band to phone.

---

## 0. Summary

| Feature | Commands | Status | What OpenMemeBand does |
|---|---|---|---|
| Emergency SOS | 21/0 read, 21/1 write (whole message), B→P 21/10 "text my contacts", 21/11 ended, 21/8 MIUI SOS sync | Field layout known. A test Band 10 has never answered 21/0 | Reads first, then writes the band's own message back with only the switch and contacts replaced. Shows the fall detection, SMS and emergency-services flags read-only. Counts 21/10 requests but sends no texts |
| Tasks (to-dos) | The band's one task list. 17/14 list, 17/15 create, 17/17 edit, 17/18 delete, 17/20 tick (both ways) | Reminders and to-dos are one list on a Band 10 (confirmed). How the band treats a ticked repeating task is not yet confirmed | One **Tasks** screen that edits the band's list directly, with no phone copy. Ticks where the band keeps a done state |
| Cycle | Fitness type 8: 8/20 read band history, 8/38 config, 8/39 predictions on/off, 8/40 band reminders | Not yet confirmed on hardware. Two config shapes exist; a capability bit picks one | Off by default. When on, asks 8/20 first: an answer means the band keeps its own history (merge, then send history and settings); no answer within 5 s means it needs a day table. Hidden, and nothing sent, while the saved profile says male (`UserProfile.sex` 1); the logged data stays on the phone |

---

## 1. Emergency SOS (type 21, `Command.23` Phonebook)

### 1.1 Commands

| Cmd | Dir | Body | Notes |
|---|---|---|---|
| 21/0 | P→B | none | Get the SOS setup. The reply carries `Phonebook.1` EmergencyContact |
| 21/1 | P→B | `Phonebook.1` EmergencyContact | Set. Always read first, and send the **whole** message back with the edits. The reply's content is not known; read 21/0 again about 0.8 s later to see what the band kept |
| 21/8 | B→P | none | The band asks for a sync with the phone's own MIUI SOS settings. Ignore it |
| 21/10 | B→P | `Phonebook.7` HelpRequest | The band asks the phone to text its location to the contacts (SOS button or fall). OpenMemeBand doesn't send texts; it only counts the request |
| 21/11 | B→P | none | The band ended the fall-detection/SOS flow. Log it |

### 1.2 EmergencyContact (`Phonebook.1`)

| # | Type | Meaning |
|---|---|---|
| 1 | bool | SOS switch. Always write it |
| 2 | ContactInfo | First contact (called first) |
| 3 | bool | Unknown. Send false; preserve the band's value |
| 4 | repeated ContactInfo | The other contacts |
| 5 | enum | Fall detection: 0 not supported, 1 on, 2 off |
| 6 | bool | Call emergency services |
| 7 | enum | Text location by SMS: 0 not supported, 1 on, 2 off |

ContactInfo: `1` name (string), `2` number (string).

- At most 3 contacts in total.
- The band places the calls itself, over the phone's Bluetooth link.

HelpRequest (`Phonebook.7`): `1` repeated string numbers, `2` u32 kind (1 = SOS button, otherwise fall).

### 1.2a When the app shows it

The Emergency SOS entry shows only for a band that has sent a setup in reply to 21/0, in this session or an earlier one (remembered per band, `features/BandSupport.kt`). An answer without a setup counts as "not offered". Unanswered or refused means hidden. On a test Band 10 (firmware 3.2.7) 21/0 has never been answered, so the entry is hidden.

Capability bit `0x8000` marks fall detection.

### 1.3 Write safety

- Nothing is written before a 21/0 answer on this connection. Without a `Phonebook.1` in the answer, the screen says "not on this band" and offers no writes.
- A write patches the band's own bytes: field 1 is replaced, fields 2 and 4 are removed and rewritten, and everything else (3, 5, 6, 7, unknown fields) goes back as it came.
- At most 3 contacts are written. Numbers are cleaned to digits, a leading `+`, `*` and `#`.
- Logs show the switch and counts only.

---

## 2. Tasks: reminders and to-dos (type 17, `Command.19` Schedule)

Reminders and to-dos are **one list on the band** ([spec-worldclock-reminders.md](spec-worldclock-reminders.md) §3). Confirmed on a Band 10.

- `ReminderDetails.7` says where an entry came from: absent or 0 = a plain event reminder, 1 = MIUI / Xiaomi Notes, 2 = the companion app, 3 = Xiao AI.
- Capability bit `0x20000` (to-do support) in the login capability word means the band keeps a done state for entries. A band with this bit shows the list as **Tasks**.

### 2.1 Commands

| Cmd | Dir | Body | Notes |
|---|---|---|---|
| 17/14 | P→B | none | List. The reply `Schedule.10` holds every entry and the maximum count |
| 17/15 | P→B | `Schedule.14` ReminderDetails | Create. The reply carries the new ID in `Schedule.4`, or an error in `Schedule.8` |
| 17/17 | P→B | `Schedule.15` {1 id, 2 ReminderDetails} | Edit (whole details) |
| 17/18 | P→B | `Schedule.17` {1 repeated id} | Delete |
| 17/20 | P→B | `Schedule.18` ReminderMark | Tick or untick. No answer is expected |
| 17/20 | B→P | `Schedule.18` ReminderMark | The user ticked or unticked on the band |
| 17/19, 17/21 | | | Notes to-do sync, see [spec-worldclock-reminders.md](spec-worldclock-reminders.md) §4. Consume 17/21 silently |

### 2.2 ReminderDetails fields used by tasks

| # | Type | Meaning |
|---|---|---|
| 1 | Date {1 year, 2 month, 3 day} | UTC date of the alarm. Filled even when there is no alarm, from the task's time |
| 2 | Time {1 hour, 2 minute} | UTC time, as above |
| 3 | u32 | Repeat: 0 once, 1 daily, 5 custom weekly, 6 weekly (on the start date's weekday), 7 monthly, 8 yearly, **15 no alarm** |
| 4 | u32 | Weekday mask (bit 0 = Monday), UTC |
| 5 | string | Text. Keep it to **30** characters (25 for a plain reminder) |
| 6 | bool | Text was cut |
| 7 | u32 | Source (see above) |
| 8 | u32 | Status: 1 open, 2 done. Absent reads as open |
| 9 | u64 | Last modified, Unix seconds |
| 10 | repeated SubTodo | Checklist items (not edited here; kept as they are) |

ReminderMark (`Schedule.18`): `1` id, `2` source (written only if non-zero), `3` status (1 open, 2 done), `4` time (Unix seconds), `5` sub-items (B→P only, not used).

- A new task: source 2, status 1, field 9 = now, and repeat 15 when it has no alarm.
- The band's maximum count comes in the 17/14 reply.
- A natural display order: open tasks first (newest change first), then done ones.

**Done state and repeat** are separate fields. Ticking sets field 8 to 2 and leaves fields 1–4 alone. Whether the band clears the tick when a repeating task comes round again, or still buzzes for a ticked one, is not yet confirmed. OpenMemeBand changes neither.

### 2.3 What OpenMemeBand sends

- **The band is the only store.** The Tasks screen shows the band's list as it last sent it. Every change goes out and the list is read back.
- **Every entry is shown**, including MIUI ones. They are never deleted automatically.
- **Create**: with the to-do bit (or, without a capability word, when some entry already has field 8): fields 1–5, 7 = 2, 8 = 1, 9 = now. Otherwise a plain reminder (fields 1–5).
- **Edit**: the band's own details bytes, patched:
  - field 5 only when the text changed (field 6 is then removed);
  - fields 1–4 only when the schedule changed;
  - field 9 stamped when the band has the to-do bit or the entry already has a stamp;
  - done state, source, sub-items and unknown fields stay.
- **Tick**: 17/20 with the band's ID and source, then a re-read 1.5 s later. If the band kept the old state, the same change goes once as a 17/17 with only fields 8 and 9 changed, then one more re-read. After that the user sees "The band didn't take that change".
- **Undo after delete**: 17/15 with the deleted entry's exact details.
- **Duplicates**: entries with the same text, time, repeat and done state (the app's `TaskDuplicates`). One 17/18 removes all the extras.

## 3. Cycle tracking (type 8, `Command.10` Fitness)

Not yet confirmed on hardware.

### 3.1 Commands

| Cmd | Dir | Body | Notes |
|---|---|---|---|
| 8/20 | P→B | none | Get the band's period history. Reply `Fitness.12` {1 repeated Section}. Only bands that predict on their own answer it |
| 8/38 | P→B | `Fitness.34` WomenHealth | Full config |
| 8/39 | P→B | `Fitness.35` bool | Predictions on/off |
| 8/40 | P→B | `Fitness.36` {1 repeated Reminder} | Band reminders. An empty list turns them off |

Section: `1` start, `2` end (both u32 Unix seconds, UTC midnight of the local date), `3` update time (u32 seconds), `4` deleted (bool).

Reminder: `1` type (1 period, 2 ovulation, 3 fertile window), `2` days before. Sensible defaults: 3, 1, 1.

### 3.2 WomenHealth (`Fitness.34`)

| # | Type | Meaning |
|---|---|---|
| 1 | bool | Enabled. Send true |
| 2 | bool | Predictions on |
| 3 | {1 repeated Reminder} | Band reminders |
| 4 | DayTable | Only for bands that **don't** predict (§3.3) |
| 5 | u32 | Period length setting (days) |
| 6 | u32 | Cycle length setting (days) |
| 7 | u32 | Latest period start (UTC midnight, seconds) |
| 8 | {1 repeated Section} | Periods of the last 120 days. Only for bands that predict |

DayTable:
- `1` first day (local midnight, seconds);
- `2` time zone {1 offset in quarter hours};
- `3` repeated Day {1 kind: 0 none, 1 period, 2 ovulation, 3 fertile; 2 predicted bool};
- `4` latest period start (seconds);
- `5` latest period length (days);
- `6` next event day (seconds);
- `7` next event kind (1 period, 3 fertile).

### 3.3 Which shape, and merging

Capability bit `0x100` (256) marks a band that predicts on its own.

- **Predicting bands**: read 8/20 first. Then look at the last **62 days**:
  - if the band's newest section update time is not newer than the phone's last change, send 8/38 with fields 1–3 and 5–8;
  - otherwise take the band's non-deleted sections in that window in place of the phone's records.
- **Other bands**: send 8/38 with fields 1–4.
  - The table runs from the first day of last month to the last day of next month (to today when predictions are off).
  - Days up to the end of the latest period are actual (predicted = false, except an ongoing period's days after today). Later days are forecast (predicted = true).
  - "Next" is computed from the table's last day.

OpenMemeBand doesn't use the capability bit for this. It sends 8/20 and waits 5 s: a `Fitness.12` answer means "predicting band", and silence or an error status means "table". Not yet confirmed: that a non-predicting band stays silent, and that a predicting band always answers.

How to clear cycle data on the band, or switch the band's Cycles app off, is not known. Field 1 = false has no known effect. Turning tracking off in OpenMemeBand stops sending; the band keeps what it has.

### 3.4 Predictions

How the phone computes the forecast (OpenMemeBand's `CycleForecast`):

- `fromThree(x, y, z)`: x if x equals y or z; y if y equals z; otherwise the floor of the average.
- Period length: with at least three finished periods starting in the last 120 days, `fromThree` of the newest three lengths; else the setting.
- Cycle length: with at least four period starts in the last 120 days, `fromThree` of the three gaps between the newest four; else the setting.
- Cycles repeat every cycle length from the newest start.
- Ovulation day (1-based day of the cycle): 6 for 12–19 day cycles, cycle length − 13 for 20–59, none otherwise. Fertile window: ovulation − 5 to ovulation + 4.
- A day's kind: period beats ovulation beats fertile.
- An ongoing period ends after the estimated period length (or today, if later). With predictions off, it ends today.
- Next event: the fertile window's first day when it's still ahead in the current cycle (kind 3), otherwise the next period start (kind 1).
- Setting defaults: period 5 days, cycle 28 days. Ranges: period 2–15, cycle 15–60.

### 3.5 Privacy

Logged periods and settings stay in app storage (`cycle.json`; the app doesn't allow backup). Nothing is sent while the saved profile says male; the stored data is kept. Logs and the diagnostics report carry on/off, counts and status codes only. Health Connect's `MenstruationPeriodRecord` is not read: the app only writes to Health Connect.
