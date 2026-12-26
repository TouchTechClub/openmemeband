# Weather, music, schedule and system settings (Band 10)

Wire-format facts for the protobuf services that start talking right after login.

**Confirmed on a Band 10** (fw 3.2.7): the band sends 10/3, 18/0, 17/7 and 2/42 on its own after login; it answers the weather setup commands with status-only acks; it never answers 2/24 (raise to wake) or 17/8 (sleep mode); it answers the 8/x monitoring reads within about half a second. Other items are marked **not yet confirmed** where the band's behaviour has not been seen.

Notation: `T/S` is Command type/subtype. `Command.N` is the Command field that carries the service body (`4` System, `10` Health, `12` Weather, `19` Schedule, `20` Music). Every service body is a proto2 message, and the body fields form a **oneof**: send only one body field per Command. Fields marked *req* are proto2 `required`: always write them, even when the value is 0 or "". Replies from the band may carry `Command.100` status. Common values are 0 = OK and 1 = not supported. Other values are listed per command.

Shared sub-messages:

| Name | Fields |
|---|---|
| HourMinute | 1 hour u32 *req*, 2 minute u32 *req* |
| Time | 1 hour, 2 minute, 3 second (opt), 4 millisecond (opt). It is wire-compatible with HourMinute. |
| Date | 1 year, 2 month (1–12), 3 day |
| UnitValue | 1 unit string *req*, 2 value **sint32** (zig-zag) *req* |
| Range | 1 from sint32 *req*, 2 to sint32 *req* |

---

## 1. Weather (type 10, `Command.12`)

### 1.1 Weather body (`Command.12`)

| # | Field | Used by |
|---|---|---|
| 1 | Current | 10/0 |
| 2 | Forecast | 10/1 (daily), 10/2 (hourly) |
| 3 | pressure float | Air pressure, sent alone with 10/4: the same value as Current field 9. Mi Fitness sends it when the location is the current one on devices that ask for air pressure (likely to calibrate a barometric altimeter). OpenMemeBand doesn't send 10/4. |
| 4 | LocationList `{1 repeated Location}` | 10/5 reply, 10/6, 10/8 |
| 5 | Location `{1 code string *req*, 2 name string}` | 10/3 (band→phone), 10/7 |
| 6 | Prefs `{1 temperatureScale u32, 2 warnings u32}` | 10/9 reply, 10/10 |

No weather message has a field for the data provider or source, so the band cannot show "Weather by X" ([weather-providers.md](weather-providers.md)).

### 1.2 Subtypes

| Sub | Dir | Body | Meaning |
|---|---|---|---|
| 0 | P→B | 1 Current | Current conditions for one location |
| 1 | P→B | 2 Forecast | Daily forecast. Band status: 0 ok, 1 unsupported. |
| 2 | P→B | 2 Forecast | Hourly forecast. Band status: 0 ok, 1 unsupported. |
| 3 | B→P | 5 Location | **"Please send weather for this location."** One frame per location in the band's list. |
| 5 | P→B, reply B→P | none / 4 | Get the location list. Status 1 means single-location firmware. |
| 6 | P→B | 4 | Set the whole location list, in display order (see §1.6) |
| 7 | P→B | 5 | Add one location. Status 3 means it already exists. |
| 8 | P→B | 4 | Remove the listed locations. Matching is by code; send code and name. |
| 9 | P→B, reply | none / 6 | Get prefs |
| 10 | P→B | 6 | Set prefs |
| 4 | P→B | 3 pressure | Air pressure alone (§1.1). Not sent by OpenMemeBand; not yet confirmed on hardware. |

Prefs: `temperatureScale` 1 = °C, 2 = °F. `warnings` 0 = unsupported, 1 = on, 2 = off. Send temperatures in °C; the band converts for display according to this pref.

### 1.3 What `10/3` means

The band sends `10/3` with `Weather.5 = {code, name}` for each location in its list, right after login, and presumably whenever its weather data goes stale. **This is a request, not a command that expects a same-subtype reply.** The phone answers by pushing `10/0`, `10/1` and `10/2` for that location. In those pushes, `metadata.locationKey` must equal the requested `code`. That is how the band files the data under the right location; the band has no other key. No error reply is known. If the phone has no data, it sends nothing and the band keeps whatever it had. Whether the band retries is not yet confirmed.

### 1.4 Metadata (used by Current.1 and Forecast.1)

| # | Field | Type | Notes |
|---|---|---|---|
| 1 | publicationTimestamp | string *req* | Local time with a colon offset, `yyyy-MM-ddTHH:mm:ss+hh:mm`, e.g. `2026-11-13T14:00:00+01:00` |
| 2 | cityName | string *req* | The city, or `""` |
| 3 | locationName | string *req* | Display name |
| 4 | locationKey | string | Must match the list `code` |
| 5 | isCurrentLocation | bool | Marks the GPS-derived "current location" entry. There is at most one. |

### 1.5 Payloads

**Current (`Weather.1`, 10/0)**

| # | Field | Type | Units / encoding |
|---|---|---|---|
| 1 | metadata | Metadata | |
| 2 | weatherCondition | u32 *req* | Condition code (§1.7) |
| 3 | temperature | UnitValue | value = integer °C, unit `"℃"` (U+2103) |
| 4 | humidity | UnitValue | value = %, unit `"%"` |
| 5 | wind | UnitValue | value = **Beaufort force** 0–12, unit = **wind direction in degrees as a decimal string** (e.g. `"225"`) |
| 6 | uv | UnitValue | value = UV index rounded to an integer, unit `""` |
| 7 | aqi | UnitValue | value = AQI number, unit = category label string (e.g. `"Moderate"`, or `"Unknown"`), sent in the band's language. Which AQI scale the band assumes (US EPA or CN) is not known. |
| 8 | warnings | `{1 repeated Warning}` | Alerts (below). May be empty. |
| 9 | pressure | float | Pascals (hPa × 100). Not yet confirmed on the Band 10 UI. |

Warning (alert): `1 type` string *req*, `2 level` string *req*, `3 title`, `4 description`, `5 id` (all strings). The allowed vocabulary for `type` and `level` is not known, so use free text and expect the band to show title and description only. The band shows alerts only when Prefs.warnings = 1.

**Forecast (`Weather.2`, 10/1 and 10/2)**: `1 metadata` *req*, `2 entries {1 repeated Entry}` *req*.

| # | Entry field | Daily (10/1) | Hourly (10/2) |
|---|---|---|---|
| 1 | aqi UnitValue | day AQI + label | `{0, "Unknown"}` |
| 2 | conditionRange Range | from = day condition, to = night condition (may be the same code) | from = 0, **to = condition** |
| 3 | temperatureRange Range | **from = max, to = min**, °C | from = 0, **to = temperature** |
| 4 | temperatureSymbol string | `"℃"` | `"℃"` |
| 5 | sunriseSunset `{1 sunrise, 2 sunset}` strings *req* | Same timestamp format as metadata, `""` if unknown | omit |
| 6 | wind UnitValue | optional | Beaufort + direction, as in Current |

- **Daily:** entry 0 is today. Send today plus up to 6 more (7 total). Entries carry no dates; position is the day offset.
- **Hourly:** send up to 23 entries. They carry no timestamps; position is the hour offset. The first entry is presumably the hour containing `publicationTimestamp` (not yet confirmed).

### 1.6 Location list management

- **Get:** 10/5 with no body. The reply carries `Weather.4` with `{code, name}` items in display order. Duplicates are possible; remove them.
- **Add:** 10/7 `Weather.5 {code, name}`.
- **Remove:** 10/8 `Weather.4 {items}`.
- **Set/reorder:** 10/6 `Weather.4 {items}`, in display order. To put a new current location at the top:
  1. Get the list (10/5).
  2. Build a new list: **the current location first**, then every other existing entry except the old current-location key.
  3. Send it with 10/6.

  Whether 10/6 deletes entries left out of the list is not yet confirmed. The safe sequence is: add missing entries (10/7), send the order (10/6), re-read the list (10/5), then remove extras (10/8).
- **No "set default" command exists.** The default is the first list position. "Current location" is marked by position 0 plus `metadata.isCurrentLocation = true` in the weather pushes.
- **Capacity:** plan for at most 5 entries (the current location plus 4 cities). The band's real limit is not yet confirmed.
- **Codes are opaque strings to the band.** Any stable, unique string should work. OpenMemeBand uses codes such as `omb:current`.

### 1.7 Weather condition codes

The Band 10 icon for each code is not yet confirmed. Never send a code above 33.

| Code | Meaning | Code | Meaning | Code | Meaning |
|---|---|---|---|---|---|
| 0 | Clear/sunny | 12 | Heavy rainstorm | 24 | Rainstorm→downpour |
| 1 | Cloudy (partly) | 13 | Snow showers | 25 | Downpour→heavy rainstorm |
| 2 | Overcast | 14 | Light snow | 26 | Light→moderate snow |
| 3 | Shower | 15 | Moderate snow | 27 | Moderate→heavy snow |
| 4 | Thunderstorm | 16 | Heavy snow | 28 | Heavy snow→blizzard |
| 5 | Hail | 17 | Blizzard | 29 | Dust |
| 6 | Sleet | 18 | Mist/fog/haze | 30 | Windy |
| 7 | Light rain | 19 | Freezing rain | 31 | Strong sandstorm |
| 8 | Moderate rain | 20 | Sandstorm | 32 | Moderate fog |
| 9 | Heavy rain | 21 | Light→moderate rain | 33 | Snow |
| 10 | Rainstorm | 22 | Moderate→heavy rain | | |
| 11 | Downpour | 23 | Heavy rain→rainstorm | | |

OpenMemeBand's mapping from WMO weather codes (what Open-Meteo returns), from `WeatherMusic.conditionFromWmo`:

| WMO code(s) | Band code |
|---|---|
| 0 | 0 |
| 1, 2 | 1 |
| 3 | 2 |
| 45, 48 | 18 |
| 51, 53, 55, 61 | 7 |
| 63 | 8 |
| 65 | 9 |
| 56, 57, 66, 67 | 19 |
| 71, 77 | 14 |
| 73 | 15 |
| 75 | 16 |
| 80, 81 | 3 |
| 82 | 10 |
| 85, 86 | 13 |
| 95 | 4 |
| 96, 99 | 5 |
| anything else | 1 |

### 1.8 Locations left by other apps

A band that was used with another companion app may still hold that app's locations, with codes the app made up (seen on a test band: `accu:3352053`, and a placeholder entry named "Weather"). The band keeps them, and keeps sending 10/3 for them on every connect, until they are removed. Nothing else happens to them. Choose one of these:

1. **Adopt them:** geocode the `name` and answer 10/3 with `locationKey = code`.
2. **Replace them (recommended):** remove them with 10/8, then install your own codes.

### 1.9 Recommended minimal implementation

After login (and after a reconnect):

1. Send 10/10 `Prefs{1: scale}`.
2. Send 10/5. If the status is 1, the band is single-location: send 10/7 for the location, then step 6.
3. From the reply, decide the target list: `[current(code = "omb:current"), …saved cities]`, at most 5. Remove everything else with one 10/8, including leftovers from other apps and duplicates.
4. Send 10/7 for each target code not on the band. Ignore status 3.
5. Send 10/6 with the target list in order, current first.
6. For each location, send 10/0, then 10/1, then 10/2. Use `locationKey = code` and set `isCurrentLocation` only on the GPS entry.

On each band `10/3 {code}`:

- If the code is known and the data is under about 30 min old, push 10/0, 10/1, 10/2 for it.
- If the data is older, fetch first, then push.
- If the code is unknown, either remove it (10/8) or ignore it.

To push updates unprompted, repeat step 6 whenever new data arrives (e.g. every 30–60 min while connected) and when the °C/°F pref changes (10/10). The band accepts these pushes at any time, without a 10/3 first.

---

## 2. Music (type 18, `Command.20`)

Music body: `1 MusicInfo`, `2 MediaKey`. Fields 3–15 belong to on-watch music storage and transfer, for watches that can store music. They are not media control and are not needed.

| Sub | Dir | Body | Meaning |
|---|---|---|---|
| 0 | B→P | none | **"Send me the now-playing state"**: the band's music screen opened (`18/0` is also seen right after login) |
| 1 | P→B | 1 MusicInfo | Now-playing state. This is the reply to 18/0 and also the unprompted push. |
| 2 | B→P | 2 MediaKey | Button pressed on the band |

**MusicInfo**

| # | Field | Type | Notes |
|---|---|---|---|
| 1 | state | u32 *req* | 0 = nothing, 1 = playing, 2 = paused. Values 3 and 10 also exist; meaning not known (possibly stopped/other). |
| 2 | volume | u32 | Phone media volume **0–100 %** (`round(100·level/max)`) |
| 3 | string | string | Meaning not known. Album is the obvious candidate; leave it empty. |
| 4 | track | string | Title |
| 5 | artist | string | |
| 6 | position | u32 | **Seconds** |
| 7 | duration | u32 | **Seconds** |

When nothing is playing, send `{state: 0, volume}` only. Otherwise send every field and use `""` for missing strings.

**MediaKey** (18/2): `1 key` *req*, `2 volume`.

| key | Action |
|---|---|
| 0 | Play |
| 1 | Pause |
| 2 | Exists, meaning not known (maybe play/pause toggle) |
| 3 | Previous |
| 4 | Next |
| 5 | Volume. `volume` is the band's requested level, 0–100. Compare it with the current phone volume and step up or down. 100 may also mean "volume up" and 0 "volume down"; treating it as the target level covers both readings. |

No ack for 18/2 is known. After acting on a key, push 18/1 with the new state.

**When to push 18/1:**

- in reply to every 18/0;
- on any change of play state, track metadata or volume (from the Android `MediaSession` / `AudioManager` callbacks);
- optionally every few seconds while playing, to correct position drift. Whether the band runs its own progress bar between updates is not yet confirmed.

---

## 3. Schedule (type 17, `Command.19`)

### 3.1 Schedule body

| # | Field | Used by |
|---|---|---|
| 1 | Alarms list | 17/0 reply |
| 2 | AlarmDetails [createAlarm] | 17/1 |
| 3 | AlarmInfo [editAlarm] | 17/2, 17/5 |
| 4 | u32 ackId | Reply to a create: new id |
| 5 | `{1 repeated u32 id}` [deleteAlarm] | 17/4 |
| 6 | bool | unknown |
| 7 | **HolidayCalendar** | 17/7 (B→P), 17/6 (P→B) |
| 8 | enum u32 (default 1) | unknown |
| 9 | SleepMode | 17/8 reply, 17/9 |
| 10 | Reminders list | 17/14 reply |
| 11 | WorldClocks `{1 repeated string}` | 17/10 reply, 17/11 |
| 12 | string | unknown |
| 13 | u32 worldClockStatus | 0 on create/edit |
| 14 | ReminderDetails [createReminder] | 17/15 |
| 15 | ReminderInfo [editReminder] | 17/17 |
| 16 | AlarmRing `{1 action, 2 {1 id, 2 time s, 3 label}}` | 17/16 (phone-alarm linkage) |
| 17 | `{1 repeated u32 id}` [deleteReminder] | 17/18 |
| 18 | message | unknown; reminder-related |

### 3.2 `17/7` is the statutory holiday/workday calendar request

`17/7 {19{7{1: Y}}}` is the band asking for **the official public-holiday calendar for year Y**. A test Band 10 sent 2026 and 2027, i.e. this year and next. The calendar drives two alarm repeat modes: 2 = "Workdays" and 3 = "Days off". These follow the region's legal holidays, including make-up working weekends.

The answer is **17/6**, `Schedule.7 = {1 year u32, 2 repeated string freeday, 3 repeated string workday}`. Year 0 or 1970 may stand for "this year" and 1971 for "next year". The date-string format is not known (probably `yyyyMMdd` or `yyyy-MM-dd`). Not yet confirmed on hardware.

**Recommendation: do not reply.** OpenMemeBand never answers 17/7, and a test Band 10 works normally without an answer. With empty lists, modes 2/3 would presumably fall back to plain Mon–Fri / Sat–Sun (not confirmed). Either way, don't offer modes 2/3 in an alarm UI.

### 3.3 Alarms

**AlarmInfo:** `1 id u32` (assigned by the band, starts at 1), `2 AlarmDetails`.

**AlarmDetails**:

| # | Field | Type | Values |
|---|---|---|---|
| 2 | time | HourMinute/Time | 24-hour local time. Seconds (Time field 3) are usually 0. |
| 3 | repeatMode | enum u32 (always written) | 0 = once, 1 = daily, 2 = workdays (holiday calendar), 3 = days off (holiday calendar), 4 = Mon–Fri, 5 = custom weekly. Values 6, 7, 8 and 15 also exist (reminder modes or unknown). |
| 4 | repeatFlags | u32 | Only for mode 5. Bitmask with **bit0 = Mon … bit6 = Sun** (Mon=1, Tue=2, Wed=4, Thu=8, Fri=16, Sat=32, Sun=64; Mon–Fri = 31). |
| 5 | enabled | bool (always written) | |
| 6 | label | string | Whether the Band 10 shows it is not yet confirmed. |
| 7 | smart | enum u32 | 1 = smart wake, 2 = normal. 0 = unset. |

**Alarms list** (17/0 reply, `Schedule.1`):

| # | Field | Notes |
|---|---|---|
| 1 | repeated AlarmInfo | |
| 2 | maxAlarms u32 | e.g. 10 |
| 3 | bool | probably a capability flag (smart wake or holiday calendar) |
| 4 | bool | probably the other of those two flags |

Which of fields 3 and 4 is which is not known.

| Sub | Dir | Body | Notes |
|---|---|---|---|
| 0 | P→B, reply | none / 1 | List alarms |
| 1 | P→B | 2 AlarmDetails | Create. The reply carries `Schedule.4 ackId` with the new id. Re-read with 17/0 afterwards. |
| 2 | P→B | 3 AlarmInfo | Edit by id. |
| 4 | P→B | 5 `{ids}` | Delete one or more |
| 5 | P→B | 3 AlarmInfo | **Enable/disable** toggle. Send the full alarm with the new `enabled`. |
| 3 | ? | ? | Meaning not known; possibly the band reporting a change. |
| 16 | both | 16 | Ringing linkage with the phone's own alarm app: action 0 = ring, 1 = dismiss, 2 = snooze. Optional. |

### 3.4 Other schedule subtypes

| Feature | Get | Set/other | Body |
|---|---|---|---|
| Sleep mode | 17/8 | 17/9 | `9 {1 enabled (bool/u32) *req*, 2 schedule {1 start HM, 2 end HM, 3 u32 = 0}}`. A test Band 10 never answers 17/8. |
| World clocks | 17/10 | 17/11 set (full list); 17/13 possibly delete/status (not confirmed) | `11 {1 repeated string city code}`. The codes are Xiaomi's own, e.g. `C173` = Europe/Lisbon, `C151` = Australia/Sydney. See [spec-worldclock-reminders.md](spec-worldclock-reminders.md). |
| Reminders | 17/14 (reply `10 {1 repeated ReminderInfo, 2 max u32}`) | 17/15 create (`14`), 17/17 edit (`15`), 17/18 delete (`17 {ids}`) | below |
| To-do sync | — | 17/19 | See [spec-sos-todo-cycle.md](spec-sos-todo-cycle.md) |

**ReminderInfo:** `1 id`, `2 ReminderDetails`. **ReminderDetails:**

| # | Field | Values |
|---|---|---|
| 1 | Date | |
| 2 | Time | |
| 3 | repeatMode | 0 once, 1 daily, 5 weekly, 7 monthly, 8 yearly |
| 4 | repeatFlags | Weekday bitmask for weekly; 64 seen when unset |
| 5 | title | string |

Reminder date and time are UTC wall-clock values, and the weekday bits follow the UTC date. See [spec-worldclock-reminders.md](spec-worldclock-reminders.md).

---

## 4. System `2/42` and settings

### 4.1 `2/42`: misc setting changed on the band

`2/42` is band→phone. Its body is `System.35` = **MiscSettingSet**, the same message the phone writes with 2/15. A test Band 10 sent `4{35{3{1:0}}}`: **WearingMode = 0, "band" (worn on the wrist)**. The other modes are 1 = pebble/clip and 2 = necklace (Band 10 accessory modes). The band reports the mode at connect and when it changes. **No reply is expected.**

MiscSettingSet (`System.35`) is written with 2/15 and read with 2/14 `System.34 {1 items}`. Field 1 is a bitmask: bit k asks for MiscSettingSet field k+1 (1 = notification options, 2 = DND sync, 4 = wearing mode, 256 = update settings; see [spec-band-settings-extra.md](spec-band-settings-extra.md) §6):

| # | Sub-message | Meaning |
|---|---|---|
| 1 | `{1 wakeScreen, 2 onlyWhenPhoneLocked, 3 onlyWhenWorn, 4 enum 0–2}` | Notification behaviour. Fields 1–3 are u32: 0 = leave unchanged, 1 = on, 2 = off. Field 4's meaning is not known. |
| 2 | `{1 enabled u32 0/1}` | Sync DND with the phone |
| 3 | `{1 mode, 2 power mode}` | Wearing mode (above; [spec-band-settings-extra.md](spec-band-settings-extra.md) §6) |
| 4–8, 10 | bool / u32 messages | Not used by OpenMemeBand; meanings on bands not known |
| 9 | `{1 bool, 2 {1 download on Wi-Fi only, 2 update when idle}}` | Update settings |

### 4.2 Settings-screen reference

System settings use type 2 with the body in `Command.4`. Monitoring settings use type 8 with the body in `Command.10` (Health).

| Setting | Get | Set | Field | Structure / values |
|---|---|---|---|---|
| DND state | 2/22 | 2/23 (both directions) | System.11 | `{1 status}`: 0 = DND on, 2 = off. The phone sends 2/23 when its DND changes; the band sends 2/23 when DND is changed on the band. Not yet confirmed on hardware. |
| DND sync toggle | 2/14 (`34 {1:2}`) | 2/15 | System.35.2 | `{1 enabled 0/1}` |
| No DND permission | — | 2/64 | System.45 | `{1: 1}`, phone→band: the phone has no DND access, so it can't follow the band's DND. Not yet confirmed on hardware. |
| Band's own DND schedule | — | — | | No command known on the Band 10. Newer firmware has DND rule sync (2/109 get, 2/110 sync, both directions, System.71), behind third-word capability bit `0x4`; not yet confirmed on hardware. |
| Raise to wake | 2/24 | 2/25 | System.7 | `{1 mode, 2 start Time, 3 end Time, 4 sensitivity}`. Mode: 0 = all day, 1 = scheduled, 2 = off (3 also exists). Sensitivity is 0–2. A test Band 10 never answers 2/24. |
| Language | — | 2/6 | System.20 | `{1 code}`: lowercase locale such as `en_us`, `en_in`, `pt_pt`. Always send a country: a language chosen in the app has none, so OpenMemeBand adds the phone's when the phone is in the same language, else the language's usual one. It sends the phone's language by default, or the app's own when that switch is on. |
| 12/24-hour | — | 2/3 (clock set) | System.4 field 4 | `isNot24hour` bool, inside the Clock message ([transport.md](transport.md) §4) |
| Units (metric/imperial) | — | — | | No command known. The temperature unit is weather pref 10/10. |
| Display items (app list) | 2/29 | 2/30 | System.10 | `{1 repeated {1 code, 2 name, 3 disabled, 4 isSettings u32, 5 u32 = 1, 6 inMoreSection}}`. Send all items, enabled ones first in order. See [spec-display-layout.md](spec-display-layout.md). |
| Password (screen lock) | 2/9 | 2/21 | System.19 | `{1 state, 2 password string, 3 u32}`. State: 1 = off, 2 = on. Field 3 is 0 when the band returns it. |
| Wearing mode | 2/14 (`34 {1:4}`); 2/42 push | 2/15 | System.35.3 | §4.1 and [spec-band-settings-extra.md](spec-band-settings-extra.md) §6 |
| Heart-rate monitoring | 8/10 | 8/11 | Health.8 | `{1 disabled bool, 2 interval u32 (0 = smart, 1/10/30 min), 3 highAlarm bool, 4 highThreshold bpm (100–150), 5 {1 advanced bool}, 7 u32 = 1, 8 {1 lowAlarm bool, 2 lowThreshold 40/45/50}, 9 breathingScore, 10 irregularRhythm, 11 sleepRespRate}`. Fields 9–11: 0 = unsupported, 1 = on, 2 = off. |
| SpO2 monitoring | 8/8 | 8/9 | Health.7 | `{1 allDayCapable u32, 2 mode (0 = off, 1 = sleep only, 2 = all day), 3 interval min (10/30; 0 on plain-switch models), 4 {1 lowAlarm bool, 2 threshold 90/85/80}}` |
| Stress | 8/14 | 8/15 | Health.10 | `{1 allDay bool, 2 {1 relaxReminder bool, …}}` |
| Standing reminder | 8/12 | 8/13 | Health.9 | `{1 enabled, 2 start HM, 3 end HM, 4 dnd, 6 dndStart, 7 dndEnd}` |

For every set, read back with the matching get. The band answers a set with the same type/subtype and `Command.100` status (0 = ok, 1 = unsupported). Other status values are not known. When writing, keep the raw bytes the band sent and change only the fields the user touched, so fields that aren't modelled survive.

---

## Open questions to check on the band

1. Does 10/6 delete entries that are missing from the list?
2. What is the maximum number of locations?
3. Which hour does hourly forecast entry 0 cover?
4. Is pressure in Pa, and does the Band 10 show it? Does the Band 10 want 10/4?
5. What do Music field 3 and MediaKey key 2 mean?
6. What date-string format does the 17/6 holiday reply use?
7. Does the alarm label (AlarmDetails.6) show on the Band 10?
8. What does 17/3 mean?
9. Where are distance units and the band's own DND schedule set?
