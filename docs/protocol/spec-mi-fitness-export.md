# Mi Fitness personal-data export ("data copy"): file format

A user of Mi Fitness can download a copy of their own data from the privacy page of their Xiaomi account. Xiaomi calls it a "copy of personal data". It is a set of password-protected zips of CSV tables. OpenMemeBand imports it to backfill health history that the band no longer holds.

This file covers getting the export, the zip, the CSV dialect, timestamps, and the columns, `Key` values and JSON `Value` fields of the health tables:

| Table (file-name suffix) | What it holds | Import priority |
|---|---|---|
| `hlth_center_fitness_data.csv` | Per-sample data (HR, steps, calories, SpO2, stress, …) and per-session data (sleep, resting HR, manual readings) | **High** |
| `hlth_center_aggregated_fitness_data.csv` | Per-day aggregates (steps, calories, HR, SpO2, stress, stand, …) | **High** |
| `hlth_center_sport_record.csv` | One summary row per workout | **High** |
| `hlth_center_sport_track_data.csv` | One row per GPS workout, holding a *link* to a GPX file | Medium (the links expire) |

**Seen in a real export** means checked in a structure-only scan of one real export from a Band 10 account (2026-11, §13). **Not yet seen in a real export** marks fields and behaviour that are expected but haven't shown up yet.

---

## 0. At a glance

| Item | Answer |
|---|---|
| Where | account.xiaomi.com → Privacy → Manage your data → Mi Fitness → download |
| Delivery | An e-mail with a download link and the zip **password**. The link opens a login-gated page listing "File #1", "File #2", … |
| Archives | One or more password-protected zips, one per server region, named like `<YYYYMMDD>_<accountId>_MiFitness_<region>_data_copy.zip` (`or1`, `c3`, …). Each holds the **whole set of tables**. Seen in a real export |
| Encryption | **ZipCrypto** (deflated or stored), one password for all zips. Seen in a real export. Support WinZip-AES too, in case it appears |
| Members | Flat CSVs named `<YYYYMMDD>_<accountId>_MiFitness_<table>.csv`, plus `MiFitness_data_copy_guide.pdf` (in Chinese). From about 14 to 34 members, depending on the services the account uses |
| CSV dialect | UTF-8, comma separator, RFC 4180 quoting (JSON with doubled quotes), one header row. No BOM and LF line endings in a real export; accept a BOM and CR LF too |
| Long-table shape | `Uid, Sid, Key, Time, Value, UpdateTime` (+ `Tag` for aggregates, + `Category` for workouts) |
| Time | Unix **seconds**, UTC. The local offset is only inside some JSON values: `timezone` in **15-minute units**, or `zone_offset` in **seconds** |
| Size | `fitness_data` can exceed 200–300 MB and 2–3 million rows, so stream it |
| Content limit | Only what was synced to Xiaomi's cloud |

---

## 1. Getting the export

### 1.1 Request

1. Sign in at `account.xiaomi.com`. A new login may need a 6-digit e-mail code and a slide captcha.
2. Go to **Privacy** → **Manage your data** → **Mi Fitness** → the download button ("Download a copy"). The site asks for an e-mail address for the request and may send another verification code. A 60-second countdown runs before **OK** works.
3. The site says preparing the copy can take up to **15 working days**. In practice the e-mail often arrives within minutes.

Asking for codes too often triggers "Too many frequent attempts".

### 1.2 The e-mail and the password

| Item | Value |
|---|---|
| Subject (English) | "Copy of personal data- MI Fitness" |
| Subject (Chinese) | 小米运动健康-个人数据副本 |
| Download link | On `tools.privacy.mi.com`. The page needs a Xiaomi login, then lists "File #1", "File #2", … with one zip each |
| Password | In the **same** e-mail, after text like "the password to access the file is as follows:" (Chinese body: 数据文件已加密 … 密码如下) |
| Link lifetime | 7 days |
| Password reuse | Every export comes with a new password. Don't store an old one |

For the app: the user downloads the zip(s) and types or pastes the password. OpenMemeBand never logs in for them. All zips of one export share the e-mail's single password. Seen in a real export.

---

## 2. The zip

### 2.1 Encryption method

- A real export used **ZipCrypto** for every member, deflated or stored.
- `java.util.zip` decrypts neither ZipCrypto nor AES. **zip4j** (Apache-2.0, runs on Android) handles both, and streams members.
- Support ZipCrypto and WinZip-AES (AE-1/AE-2, 128/192/256). Log the encryption method of each member on import (zip4j exposes it).

### 2.2 Names and layout

- **Zip name**: `<YYYYMMDD>_<accountId>_MiFitness_<region>_data_copy.zip`. The date is the export date. Browsers may add suffixes when several downloads have the same name.
- **Several zips, one per server region.** Each holds the whole set of tables, not parts of a table. In a real export, the `or1` zip held everything from the band (model `miwear.watch.o66gl`), and the `c3` zip held a few days of phone-pedometer steps (model `mihlth.xiaomi.fitness.phone`). Importing both is harmless.
- **Members** are flat at the zip root, with no folders. Names follow `<YYYYMMDD>_<accountId>_MiFitness_<table>.csv`. **Match on the `_<table>.csv` suffix (case-insensitive), never on the full name.**
- **Tables:**

| Table suffix | Contents | Use |
|---|---|---|
| `hlth_center_fitness_data` | Samples and sessions (§4) | import |
| `hlth_center_aggregated_fitness_data` | Daily aggregates (§5) | import |
| `hlth_center_sport_record` | Workouts (§6) | import |
| `hlth_center_sport_track_data` | GPX links (§7) | optional |
| `hlth_center_data_source` | Source devices: `sid` → model and name (§8) | import (for attribution and de-duplication) |
| `user_fitness_data_records`, `user_fitness_with_uuid_data_records` | Older copies of health data (`tag, key, time, value`, the second also `record_id`) | ignore |
| `user_member_profile`, `user_fitness_profile`, `user_device_setting`, `user_health_plan_records`, `hlthappUserFeedback`, `user_pk_record`, `user_pk_invite_record`, `user_pk_result_statistics`, `tws_user_privacy_history` | Profile, goals, settings, feedback, challenges, earbuds | ignore (privacy: never read them) |
| `MiFitness_data_copy_guide.pdf` | Xiaomi's own description of the tables, in Chinese. It names columns but not value shapes | ignore |

### 2.3 CSV dialect

| Property | Value |
|---|---|
| Encoding | UTF-8. A real export had **no BOM**; accept one (U+FEFF) at the start of the file |
| Separator | `,` |
| Quoting | RFC 4180: the JSON `Value` is wrapped in `"` with inner quotes doubled (`"{""time"":…}"`) |
| Header row | One, always. The `hlth_center_*` tables use **CapitalCase** (`Uid`, `Sid`, `Key`, `Time`, `Value`, `UpdateTime`). Some other tables use lower case (`sid`, `model`, `name`) |
| Line breaks | One record per line; values are single-line JSON. LF in a real export; accept CR LF too |
| Wrapped lines | Some copies are said to wrap **every line, header included,** in one more pair of quotes, sometimes without escaping the inner ones. Not seen in a real export. If a line parses as a single field containing commas, re-parse its content; if it doesn't parse but starts and ends with `"`, strip those two and parse again |
| Bad rows | A `Value` that isn't JSON can occur. Skip the row and count it |
| Size | `fitness_data` can be 200–300 MB and 2–3 million rows |

In a real export every row had the header's column count.

**Parse by header name, not by column index.** The column order differs between tables (§4–§7). Lower-case the names before matching.

---

## 3. Timestamps and time zones

| Field | Unit | Zone |
|---|---|---|
| `Time` column | Unix seconds | UTC instant |
| `UpdateTime` column | Unix seconds: when the row was last written to the cloud | UTC |
| JSON `time`, `date_time`, `start_time`, `end_time`, `bedtime`, `wake_up_time`, `device_bedtime`, `device_wake_up_time` | Unix seconds | UTC |
| JSON `timezone` (sleep sessions, sport records, manual readings) | Offset from UTC in **15-minute units**, signed. For example 36 = +09:00 and −20 = −05:00. The same unit as the band's file header ([spec-activity-daily.md](spec-activity-daily.md) §1) | — |
| JSON `zone_offset` (all-day sleep aggregate) | Offset from UTC in **seconds** | — |
| Sport-record JSON may use `time_zone` as an alias of `timezone`, and `timestamp` as an alias of `time` | — | — |

Rules for the importer:

1. Treat every timestamp as a UTC instant.
2. For a record's local offset, use its JSON `timezone` × 900 s, or its `zone_offset` in seconds. Every sleep and sport row has `timezone`; per-minute rows (`heart_rate`, `steps`, `calories`, `spo2`, `stress`) never do (seen in a real export). Use the device's current zone for those. That is wrong for history recorded while travelling, which is acceptable.
3. **Daily aggregate rows** (`daily_report`): `Time` is **UTC midnight of the local date**. Seen in a real export: a day's steps equal the per-minute steps summed over the local day for every day checked.
4. Workouts: take the start from the JSON `start_time`. The sport `Time` column equals `start_time` (seen in a real export).
5. Sanity-filter instants. Some band rows carry a 2000-12-31 date (the band before its clock was set). Reject anything before 2014 or more than a day in the future, and count the drops.

---

## 4. `hlth_center_fitness_data.csv`: samples and sessions

### 4.1 Columns

| # | Header | Meaning |
|---|---|---|
| 0 | `Uid` | Xiaomi account ID. **Drop it**: it is personal and not needed |
| 1 | `Sid` | Source ID: which device or phone wrote the row. Join with `hlth_center_data_source` (§8) |
| 2 | `Key` | Record type (§4.2) |
| 3 | `Time` | Unix s |
| 4 | `Value` | JSON object |
| 5 | `UpdateTime` | Unix s |

### 4.2 Key catalogue

"Seen" means seen in a real export. "Import" is OpenMemeBand's plan.

| Key | Granularity | Value JSON fields (units) | Seen | Import |
|---|---|---|---|---|
| `heart_rate` | Per minute (automatic HR) | `time`; `bpm`; `type` (int, always 0 so far, meaning unknown) | yes | **yes**. Skip `bpm` ≤ 0. A valid range is 20–250 |
| `single_heart_rate` | One manual measurement | `time`, `bpm`, `timezone` | yes | **yes** (manual HR) |
| `resting_heart_rate` | One per day | `date_time` (UTC midnight day anchor), `bpm`, `timezone` | yes | **yes** |
| `steps` | Per minute, **deltas** (the day's sum is the day's total) | `time`; `steps`; `distance` (m); `calories` (kcal, may be fractional) | yes | **yes** |
| `calories` | Per minute | `time`; `calories` (kcal, float) | yes | **yes** |
| `spo2` | Per automatic measurement | `time`; `spo2` (%) | yes | **yes**. Skip 0 |
| `single_spo2` | Manual measurement | `time`, `spo2` | yes | **yes** |
| `stress` | Per automatic measurement | `time`; `stress` (0–100) | yes | **yes**. Skip 0 |
| `single_stress` | Manual measurement | `time`, `stress` | yes | yes |
| `sleep` | One per sleep session | See §4.3 | yes | **yes** |
| `watch_night_sleep` | One per night (older form) | See §4.3 | no | **yes** |
| `watch_daytime_sleep` | One per nap (older form) | See §4.3 | no | **yes** |
| `valid_stand` | Per stand interval | `start_time`, `end_time` | yes | maybe (standing hours) |
| `intensity` | Moderate/high-intensity activity | only `time`; the daily aggregate has `duration` in minutes | yes | via the daily aggregate (§5) |
| `dynamic` | Activity stage | `start_time`, `end_time`, `steps`, `distance` (m), `calories`, `rise_height` (m), `type` (alias `dynamic_type`) | phone source only | no |
| `energy` | Body-energy samples | `time`, `energy`, `state`, `state_value` | no | maybe |
| `vitality` | One per day | `date_time`, `latest_accumulated_vitality`, `daily_low/medium/high_intensity_vitality`, `suggested_activity_duration`, `suggested_activity_type` | yes | yes |
| `pai` | One per day | `date_time`, `daily_pai`, `total_pai`, `low/medium/high_zone_pai` | no | maybe |
| `training_load` | One per day | `date_time`, `current_day_train_load`, `current_train_load_level`, `wtl_sum`, `wtl_sum_optimal_min/max`, `wtl_sum_overreaching` | yes | yes |
| `vo2_max` | Per estimate | `time`, `vo2_max` (mL/kg/min), `vo2_max_level` | no | yes |
| `single_temperature` | Manual measurement | `time`, `body_temperature`, `skin_temperature` (°C assumed) | no | maybe |
| `weight` | Per weigh-in (scale or manual) | `time`, `weight` (kg), `body_fat_rate` (%), `bmi` and many body-composition fields | yes (manual source) | out of scope for a band |
| `body_momentum`, `light_sensitivity_value` | | | yes (about 390 000 rows each) | no |
| `blood_pressure`, `mc_blood_pressure` | Per reading | `time`, `systolic_pressure`, `diastolic_pressure`, `pulse`, `measurement_status` | no | no (not a Band 10 feature) |
| `abnormal_heart_rate`, `high_heart_rate`, `low_heart_rate`, `abnormal_heart_beat`, `low_spo2`, `high_stress` | Alert events | not known | no | no |
| `max_heart_rate`, `min_heart_rate`, `max_spo2`, `min_spo2` | Daily extremes as their own keys | not known | no | no: prefer §5 |
| Other possible keys: `noise`, `headset`, `menstruation`, `menstrual_symptoms`, `blood_sugar`, `single_blood_sugar`, `physical_fitness_status`, `running_ability_index`, `lactate_threshold`, `grade_prediction`, `mc_ecg` | — | — | no | no |

Which keys appear depends on the devices and features the user had. Skip and count any unknown key; it isn't an error.

### 4.3 Sleep sessions (`sleep`, `watch_night_sleep`, `watch_daytime_sleep`)

Each row is **one flat object per session**. Seen in a real export (key `sleep` only).

| Field | Meaning | Unit |
|---|---|---|
| `bedtime`, `wake_up_time` | Session start and end | Unix s |
| `device_bedtime`, `device_wake_up_time` | As reported by the device, before any edit | Unix s |
| `duration` | Time in bed (= wake − bed) | **minutes** |
| `sleep_deep_duration`, `sleep_light_duration`, `sleep_rem_duration`, `sleep_awake_duration` | Stage totals | minutes |
| `awake_count` | Number of wake episodes | count |
| `avg_hr`, `max_hr`, `min_hr` | HR during sleep | bpm |
| `avg_hrv`, `min_hrv`, `max_hrv` (also camel case) | Device HRV summary, stored separately from RMSSD computed from RR intervals | ms, 5–300 |
| `avg_breath`, `avg_breath_rate`, `avgBreathRate`, `breath_rate`, `respiratory_rate`, `avg_respiratory_rate` | Mean breathing rate | breaths/min, 6–40 |
| `breath_quality`, `breathQuality`, `sleep_breath_quality`, `breathing_score`, `breath_score` | Breathing quality | 1–100 |
| `bed_timestamp`, `out_bed_timestamp` | In bed up to 12 hours before sleep, out of bed up to 12 hours after waking | Unix s |
| `sleep_efficiency` | Reported sleep efficiency | %, 1–100 |
| `avg_spo2`, `max_spo2`, `min_spo2` | SpO2 during sleep | % |
| `timezone` | Offset of the session | 15-min units |
| `version` | Record version | int |
| `date_time` (night-sleep form) | Day anchor | Unix s |
| `total_score`, `quality_score`, `duration_score`, `recover_score`, `nervous_score`, `friendly_score`, `sleep_summary`, `sleep_advice` (night-sleep form) | Scores and advice codes | — |
| `total_snore_time`, `total_dream_talk`, `sleep_trace_duration` | Phone-microphone and trace features | — |
| `items` | **Stage timeline**: an array of `{start_time, end_time, state}`. `start`/`end` may appear as aliases | Unix s |

- The `sleep` rows in a real export carry **no score**. The score is in the daily aggregate `daily_report` / `sleep` (`sleep_score`, §5.3). OpenMemeBand gives it to the day's longest session.
- A **wrapped** form also exists: `{total_duration, sleep_score, segment_details: [<flat sessions>], …, zone_offset}`. That is the shape of the daily aggregate. **Accept both forms:** if `segment_details` is present, import each element as a session.

Stage `state` codes. These are the band's own codes (see [spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §2.1):

| `state` | Stage |
|---|---|
| 2 | deep |
| 3 | light |
| 4 | REM |
| 5 | awake |
| 6 | asleep but unstaged ("sleep trace"). Not yet seen in a real export |
| 22001–22003, 22101–22107 | Codes from another stage scheme, possibly from older devices. Not yet seen in a real export. OpenMemeBand maps 22001 and 22103 to deep; 22002, 22101 and 22105 to light; 22102 to REM; 22003, 22104, 22106 and 22107 to awake |
| other | Unknown: import as "unknown", and keep the session totals |

In a real export, the item minutes per state matched the `sleep_*_duration` fields, which confirms 2 deep, 3 light, 4 REM, 5 awake.

If `items` is missing or empty, import the session with its stage totals only. When `items` is present, prefer totals summed from it; otherwise use the `sleep_*_duration` fields.

### 4.4 Quirks

- **Placeholder zeros**: rows with `bpm` 0 and zero steps exist. Zero means "no value".
- **Duplicate minutes**: some workouts have two `steps` rows with the same minute timestamp, one covering part of the minute and one the full minute. Keep the row with the larger `steps`/`distance` for that minute and `Sid`. Summing them overcounts.
- **Several sources**: the same minute can come from the band and from the phone (different `Sid`). Pick one source per day for steps rather than summing across `Sid`s.
- **Calories**: where a `steps` row has `calories`, it equals the `calories` row for that minute, so merging both is safe (seen in a real export).
- **Size**: stream row by row. Never load the whole table. Filter by key before parsing JSON.

---

## 5. `hlth_center_aggregated_fitness_data.csv`: daily aggregates

### 5.1 Columns

| # | Header | Meaning |
|---|---|---|
| 0 | `Uid` | Account (drop it) |
| 1 | `Sid` | Source |
| 2 | `Tag` | Aggregate family (§5.2) |
| 3 | `Key` | Metric |
| 4 | `Time` | Unix s: UTC midnight of the local date (§3 rule 3) |
| 5 | `Value` | JSON |
| 6 | `UpdateTime` | Unix s |

### 5.2 Tags

| Tag | Meaning |
|---|---|
| `daily_report` | One row per day and key: **the one to import**. Seen in a real export |
| `daily_mark` | `has_data` flags. Seen in a real export |
| `daily_fitness` | Goals (key `goal`). Seen in a real export |

### 5.3 `daily_report` keys

| Key | Value JSON fields (units) |
|---|---|
| `steps` | `steps`, `distance` (m), `calories` (kcal) |
| `calories` | `calories` (kcal). Equals the sum of that day's per-minute `calories` rows (seen in a real export) |
| `intensity` | `duration` (minutes of moderate/high intensity) |
| `heart_rate` | `avg_hr`, `min_hr`, `max_hr`, `avg_rhr` (resting), `latest_hr` (bpm); `abnormal_hr_count`; `warm_up_hr_zone_duration`, `fat_burning_hr_zone_duration`, `aerobic_hr_zone_duration`, `anaerobic_hr_zone_duration`, `extreme_hr_zone_duration` (time in zone, unit not yet known) |
| `spo2` | `avg_spo2`, `min_spo2`, `max_spo2`, `latest_spo2` (%); `lack_spo2_count` |
| `stress` | `avg_stress`, `min_stress`, `max_stress`; `stress_scale` = `{relax, mild, moderate, severe}` (time per level, unit not yet known) |
| `valid_stand` | `count` (standing hours), e.g. `{"count":4}` |
| `sleep` | `total_duration`, `sleep_score`, `sleep_deep/light/rem/awake_duration` (min), `avg/max/min_hr`, `avg/max/min_spo2`, `avg_breath`, `awake_count`, `sleep_stage`, `day_sleep_evaluation`, `long_sleep_evaluation`, `total_turn_over`, `total_body_move`, `total_snore`, `total_snore_disturb`, `sleep_trace_duration`, `segment_details` (list of sessions: `bedtime`, `wake_up_time`, `duration`, the stage durations, `timezone`, HR and SpO2 stats, `awake_count`). `sleep_score` and `segment_details` seen in a real export |
| `energy`, `pai`, `weight`, `blood_pressure`, `headset`, others | Not yet known |

Merging: several rows can exist for one day, from several `Sid`s or rewrites. Per day, take the **maximum** of the totals (steps, distance, calories, intensity minutes). Take avg/min/max HR, SpO2 and stress from a row whose average is > 0. The newest `UpdateTime` wins on ties.

---

## 6. `hlth_center_sport_record.csv`: workouts

### 6.1 Columns

| # | Header | Meaning |
|---|---|---|
| 0 | `Uid` | Account (drop it) |
| 1 | `Sid` | Source |
| 2 | `Key` | Exact sport name, e.g. `outdoor_running` (§6.3) |
| 3 | `Time` | Unix s: the workout start (§3 rule 4) |
| 4 | `Category` | Sport group, e.g. `running` for both outdoor and indoor running (§6.3) |
| 5 | `Value` | JSON summary (§6.2) |
| 6 | `UpdateTime` | Unix s |

Note the **different order** from `fitness_data`: `Category` sits between `Time` and `Value`.

### 6.2 Value JSON

The fields mirror the band's workout-summary fields ([spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §3.2). A field is present only when the sport has it: a dumbbell workout has no distance, pace, steps or heights.

| Field | Meaning | Unit |
|---|---|---|
| `start_time`, `end_time` | Workout start and end | Unix s |
| `time` | Record time (equals `start_time`) | Unix s |
| `timezone` | Offset | 15-min units |
| `version` | Report version | int |
| `sport_type` | **Exact sport code**, the same code space as the band's (§6.3) | int |
| `proto_type` | Probably the band file's layout family. 22 for walking and climbing, 8 for gym workouts in a real export; 1 for running elsewhere | int |
| `duration` | Workout time | s |
| `valid_duration` | Moving time | s |
| `distance` | | m |
| `corrected_distance` | e.g. a calibrated treadmill distance | m |
| `calories` | Active calories | kcal |
| `total_cal` | Including BMR | kcal |
| `avg_hrm`, `max_hrm`, `min_hrm` | Heart rate | bpm |
| `avg_pace`, `max_pace`, `min_pace` | Pace. **`max_pace` is the fastest, so the smaller number** | s/km |
| `avg_speed`, `max_speed` | Speed | km/h |
| `steps` | | count |
| `avg_cadence`, `max_cadence`, `min_cadence` | | steps/min |
| `avg_stride` | | cm |
| `rise_height`, `fall_height` | Ascent, descent | m |
| `avg_height`, `max_height`, `min_height` | Altitude | m |
| `hrm_warm_up_duration`, `hrm_fat_burning_duration`, `hrm_aerobic_duration`, `hrm_anaerobic_duration`, `hrm_extreme_duration` | Time in HR zones. Zero is valid. Missing zones stay empty. The app reads the five values in band order (extreme first) | s |
| `train_effect` | Aerobic training effect | 0.0–5.0 |
| `anaerobic_train_effect` | | 0.0–5.0 |
| `train_load`, `train_load_level` | | — |
| `vo2_max` | | mL/kg/min |
| `recover_time` | Recovery time | h |
| `energy_consume` | Body energy used | — |
| Running form: `avg_touchdown_duration`, `avg_vertical_amplitude`, `avg_vertical_stride_ratio`, `max_contact_time`, … | | |
| Swim, row, rope-skip, ball-sport and diving extras (e.g. `avg_swolf`, `row_count`, `skip_count`) | | |

There is no per-second HR, pace or steps series in this table. For HR during a workout, cut the `heart_rate` rows of §4 to the `start_time`–`end_time` window.

### 6.3 Sport codes: `sport_type`, `Key` and `Category`

`sport_type` uses **the same numbers as the band** (field 65 in [spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §3.4). `Key` and `Category` follow from it through a fixed table.

**Import rule:** map by numeric `sport_type`. If `sport_type` is missing, map the `Key` string with the tables below.

Seen in a real export: `outdoor_walking` 2 (category `walking`), `climbing` 4, `free_training` 8, `strength_training` 308, `functional_training` 319, `lower_limb_training` 321.

Codes where `Key` and `Category` differ, or where the name matters:

| Code | Key | Category | Note |
|---|---|---|---|
| 1 | `outdoor_running` | `running` | |
| 2 | `outdoor_walking` | `walking` | |
| 3 | `indoor_running` | `running` | |
| 4 | `climbing` | `climbing` | Mountaineering |
| 5 | `cross_hiking` | `cross_hiking` | Cross-country |
| 6 | `outdoor_riding` | same | Outdoor cycling |
| 7 | `indoor_riding` | same | Indoor cycling |
| 8 | `free_training` | same | |
| 9 | `pool_swimming` | `swimming` | |
| 10 | `open_swimming` | `swimming` | |
| 11 | `elliptical_trainer` | same | |
| 12 | `yoga` | same | |
| 13 | `rowing_machine` | same | |
| 14 | `rope_skipping` | same | |
| 15 | `outdoor_hiking` | same | |
| 16 | `high_interval_training` | same | HIIT |
| 17 | `triathlon` | same | |
| 19 | `basketball` | same | also 601 |
| 20 | `golf` | same | also 619 |
| 111 | `fancy_swimming` | `swimming` | Artistic swimming |
| 116 / 117 / 118 | `freediving` / `recreational_scuba_diving` / `instrument_diving` | `diving` | |
| 333 | `indoor_walking` | `walking` | |
| 1000 / 1001 | `indoor_rock_climbing` / `outdoor_rock_climbing` | `extreme_rock_climbing` | |

Everywhere else Key = Category. In code order:

| Range | Keys in code order |
|---|---|
| 100–115 | `sailboat`, `paddle_board`, `water_polo`, `aquatic_sport`, `surfing`, `canoeing`, `kayak_rafting`, `rowing`, `motorboat`, `web_swimming` (fin swimming), `driving` (110; the literal string, probably meant "diving"), 111 see above, `snorkeling`, `kite_surfing`, `indoor_surfing`, `dragon_boat` |
| 200–207 | `rock_climbing`, `skate`, `roller_skating`, `parkour`, `atv`, `paraglider`, `bmx`, `race_walking` |
| 300–332, 399 | `climbing_machine`, `climb_stairs`, `stepper`, `core_training`, `flexibility_training`, `pilates`, `gymnastics`, `stretch`, `strength_training`, `cross_fit`, `aerobics` (310), `physical_training`, `wall_ball`, `dumbbell_training`, `barbell_training`, `weight_lifting`, `dead_lift`, `bobby_jump` (burpee), `sit_ups`, `functional_training`, `upper_limb_training` (320), `lower_limb_training`, `waist_training`, `back_training`, `spinning`, `walking_machine`, `step_training`, `high_bar`, `parallel_bars`, `group_callisthenics`, `kickboxing` (330), `battle_rope`, `mixed_aerobics`; 399 `indoor_fitness` |
| 400–412, 499 | `square_dance`, `belly_dance`, `ballet`, `street_dance`, `zumba`, `national_dance`, `jazz`, `latin_dance`, `hip_hop_dance`, `pole_dance`, `break_dance` (410), `ballroom_dance`, `modern_dance`; 499 `dance` |
| 500–511 | `boxing`, `wrestling`, `martial_arts`, `taichi`, `muay_thai`, `judo`, `taekwondo`, `karate`, `free_sparring`, `swordswanship` (kendo), `fencing` (510), `jiujitsu` |
| 600–627 | `football`, `basketball`, `volleyball`, `baseball`, `softball`, `rugby`, `hockey`, `pingpong`, `badminton`, `tennis`, `cricket` (610), `handball`, `bowling`, `squash`, `billiards`, `shuttlecock`, `beach_football`, `beach_volleyball`, `sepak_takraw`, `golf`, `foosball` (620), `futsal`, `footbag`, `bocci`, `pelota`, `gateball`, `dodgeball`, `shuffle_board` |
| 700–710 | `outdoor_skating`, `curling`, `snow_sports`, `snowmobile`, `puck`, `snow_car`, `sled`, `indoor_skating`, `snowboarding`, `parallel_skiing`, `backcountry_skiing` (710) |
| 800–812 | `archery`, `darts`, `horse_riding`, `tug_of_war`, `hula_hoop`, `fly_kite`, `fishing`, `frisbee`, `shuttlecock_kicking`, `swing`, `motion_sensing_game` (810), `e_sports`, `switch_just_dance` |
| 900–904 | `chess`, `draughts`, `go`, `bridge`, `board_game` |
| 10000–10002 | `equestrian`, `track_and_field`, `racing_car` |

Notes:
- No key is known for codes 18 or 21–25 (21 is skiing). What the export writes for such workouts is not yet known.
- The bare `running`, `walking` and `swimming` appear only as categories, never as keys.

---

## 7. `hlth_center_sport_track_data.csv`: GPS

| # | Header | Meaning |
|---|---|---|
| 0 | `Uid` | Account (drop it) |
| 1 | `Did` | Device ID (named `Did` here, not `Sid`) |
| 2 | `Key` | Track class, e.g. `outdoor_run_class` |
| 3 | `Time` | Unix s, used to match a workout |
| 4 | `UpdateTime` | Unix s |
| 5 | `GPX` | **An https URL** to one `.gpx` file in Xiaomi's object store, with `Expires` and `GalaxyAccessKeyId` query parameters |

- The GPX itself is **not** in the zip.
- The links **expire**; the `Expires` parameter says when.
- Fetching them means contacting a Xiaomi host. If offered at all, make it opt-in ("fetch routes now, before the links expire"), and skip rows whose `Expires` has passed.
- To join a track to a workout, look for a sport record whose `start_time ≤ Time ≤ end_time`.
- In the real export checked, this table was present but empty (header only). Its contents are not yet seen.

---

## 8. `hlth_center_data_source.csv`

| Column | Meaning |
|---|---|
| `sid` | Joins to `Sid` (and probably `Did`) in the other tables |
| `model` | Device model string, e.g. `miwear.watch.o66gl` for a Band 10, `mihlth.xiaomi.fitness.phone` for the phone |
| `name` | Display name of the device |
| `identifier`, `alias`, `status`, `create_time`, `update_time` | Possible extra columns. `alias` is the user's own device name: **personal, drop it** |

Use it to label imported rows with the device and to choose one source per day (§4.4). Phones can be sources too.

---

## 9. What varies between exports

| Variation | Detail |
|---|---|
| Number of members | From about 14 CSVs + PDF to 34 members, growing with the services the account uses |
| Zip encryption | ZipCrypto seen; AES possible |
| Number of zips | One per server region ("File #1", "File #2", …) |
| Line wrapping | Some copies are said to wrap each line in extra quotes (§2.3) |
| Header case | CapitalCase in `hlth_center_*`, lower case elsewhere |
| Sleep value shape | Flat session vs `segment_details` wrapper (§4.3) |
| Sport JSON | Fields depend on the sport and the device |
| Device history | Data from older devices may carry other sleep-stage codes (22xxx) |
| File naming | Never hard-code full names |

---

## 10. Import design notes

1. **Input**: one or more zips plus one password, or an already-unzipped folder. Open the zips with zip4j. Read members as streams; never extract to shared storage. Only open the four `hlth_center_*` tables and `hlth_center_data_source`. Never open the profile, PK or feedback tables.
2. **Wrong password**: zip4j throws on the first member read. Probe with the smallest wanted member first (the sport table, not the 200 MB one).
3. **Parse**: CSV via header names, BOM stripped, extra-quote unwrapping (§2.3), JSON per row, unknown keys counted and skipped.
4. **Drop** `Uid`, the device `alias` and anything else personal on read.
5. **De-duplicate with band data**: the band is the better source for any period it covers. Import only days, sessions and workouts older than the first data synced from the band, or let the user pick a cut-off date. Give every imported record a stable ID: source `mifitness-export` + `Sid` + `Key` + start time. Re-importing a newer export then updates rows instead of duplicating them.
6. **Where things go** (see [spec-activity-daily.md](spec-activity-daily.md) and [spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md)):

| Export | OpenMemeBand record |
|---|---|
| `fitness_data` `steps` (+ distance, calories) | Minute samples |
| `fitness_data` `heart_rate`, `single_heart_rate` | HR samples (manual flagged) |
| `fitness_data` `spo2`/`single_spo2`, `stress`/`single_stress` | SpO2 and stress samples |
| `fitness_data` `resting_heart_rate` | Daily resting HR |
| `fitness_data` `sleep`/`watch_night_sleep`/`watch_daytime_sleep` | Sleep sessions with stages |
| `fitness_data` `training_load`, `vitality`, `vo2_max` | Training load, vitality and VO2 max |
| `aggregated_fitness_data` `daily_report` `steps`, `calories`, `intensity`, `heart_rate`, `spo2`, `stress`, `valid_stand` | Daily summary (fills days with no minute data, and checks the ones that have it) |
| `aggregated_fitness_data` `daily_report` `sleep` | The score goes to the longest session. Each segment can fill missing details on an imported sleep with the same `bedtime`, in either file order |
| `sport_record` | Workout summary |
| `sport_track_data` | Workout GPS (opt-in fetch) |

Re-importing a session fills missing sleep details or workout zone seconds on the original import. A workout must also match the sport. Overlap alone never transfers readings. These fields are included in the app's `sleep.csv` and `workouts.csv` exports (database schema 8).

7. **Health Connect**: the same rules as for band data (one source for step totals, a stable `clientRecordId`). The same history may already be in Health Connect from another app. If such records are present, skip writing the imported copy for that period, to avoid counting it twice.

---

## 11. Synthetic example rows (for unit tests)

Invented values and IDs, in the documented shapes. Each file starts with a UTF-8 BOM.

`…_MiFitness_hlth_center_fitness_data.csv`
```
Uid,Sid,Key,Time,Value,UpdateTime
100,200,heart_rate,1767254400,"{""time"":1767254400,""bpm"":61,""type"":0}",1767258000
100,200,heart_rate,1767254460,"{""time"":1767254460,""bpm"":0,""type"":0}",1767258000
100,200,steps,1767254460,"{""time"":1767254460,""steps"":42,""distance"":30,""calories"":1.5}",1767258000
100,200,steps,1767254460,"{""time"":1767254460,""steps"":88,""distance"":63,""calories"":3}",1767258000
100,200,spo2,1767254700,"{""time"":1767254700,""spo2"":97}",1767258000
100,200,stress,1767254700,"{""time"":1767254700,""stress"":28}",1767258000
100,200,resting_heart_rate,1767225600,"{""date_time"":1767225600,""bpm"":53,""timezone"":4}",1767258000
100,200,watch_night_sleep,1767221400,"{""bedtime"":1767221400,""wake_up_time"":1767247500,""timezone"":4,""duration"":430,""sleep_deep_duration"":90,""sleep_light_duration"":240,""sleep_rem_duration"":100,""sleep_awake_duration"":5,""avg_hr"":55,""items"":[{""start_time"":1767221400,""end_time"":1767226800,""state"":3},{""start_time"":1767226800,""end_time"":1767232200,""state"":2},{""start_time"":1767232200,""end_time"":1767238200,""state"":4},{""start_time"":1767238200,""end_time"":1767238500,""state"":5},{""start_time"":1767238500,""end_time"":1767247500,""state"":3}]}",1767250000
100,200,some_future_key,1767254700,"{""x"":1}",1767258000
100,200,heart_rate,1767254760,not json,1767258000
```
Expected: 1 HR sample (the 0 is dropped); 1 step minute with 88 steps and 63 m (the duplicate minute keeps the max); 1 SpO2; 1 stress; 1 resting HR; 1 sleep session of 5 stages at offset +01:00; 1 unknown key and 1 bad row counted.

`…_MiFitness_hlth_center_aggregated_fitness_data.csv`
```
Uid,Sid,Tag,Key,Time,Value,UpdateTime
100,200,daily_report,steps,1767222000,"{""steps"":8412,""distance"":6050,""calories"":310}",1767308400
100,200,daily_report,heart_rate,1767222000,"{""avg_hr"":72,""min_hr"":51,""max_hr"":148,""avg_rhr"":53}",1767308400
100,200,daily_report,valid_stand,1767222000,"{""count"":9}",1767308400
```

`…_MiFitness_hlth_center_sport_record.csv`
```
Uid,Sid,Key,Time,Category,Value,UpdateTime
100,200,outdoor_running,1767276000,running,"{""time"":1767276000,""timezone"":4,""version"":4,""sport_type"":1,""proto_type"":1,""start_time"":1767276000,""end_time"":1767278100,""duration"":2040,""distance"":5230,""calories"":356,""total_cal"":402,""avg_hrm"":148,""max_hrm"":171,""min_hrm"":98,""max_pace"":330,""min_pace"":450,""steps"":5400}",1767278500
100,200,dumbbell_training,1767283200,dumbbell_training,"{""time"":1767283200,""timezone"":4,""sport_type"":313,""proto_type"":8,""start_time"":1767283200,""end_time"":1767285000,""duration"":1800,""calories"":150,""avg_hrm"":112}",1767285500
```

Wrapped-line variant (the same header, §2.3):
```
"Uid,Sid,Key,Time,Value,UpdateTime"
"100,200,heart_rate,1767254400,"{""time"":1767254400,""bpm"":61,""type"":0}",1767258000"
```

---

## 12. Still unknown

1. Whether any region's export uses AES.
2. The lifetime of the GPX links, and whether the GPX holds HR.
3. The units of the HR-zone and stress-scale durations in `daily_report`.
4. Whether `calories` includes BMR.
5. The meaning of `type` in `heart_rate`.
6. Whether any export wraps its lines in extra quotes.

## 13. Checked on a real export (Band 10 account)

A structure-only scan of one real export (no values recorded) showed:

1. **Encryption:** ZipCrypto (deflated or stored) for every member, one password for all zips.
2. **Several zips, one per server region**, each with the whole set of tables. The `or1` zip held the band's data; the `c3` zip held a few days of phone-pedometer steps (`calories` as floats, plus a `dynamic` key).
3. `hlth_center_sport_track_data` was present but empty (header only).
4. **No BOM, LF line endings, no wrapped lines.** Every row had the header's column count.
5. **`daily_report` `Time` is UTC midnight of the local date:** its steps equal the per-minute steps summed over the local day for every one of 261 days (only 182 match the UTC day). Sport `Time` equals `start_time` (145 of 145).
6. **Sleep rows in `fitness_data` are flat** (key `sleep`, no `watch_*_sleep`): `bedtime`, `wake_up_time`, `duration` (minutes, = wake − bed), the four `sleep_*_duration` (minutes), `items[] {start_time, end_time, state}`, `timezone`, HR/SpO2 min/avg/max, but **no score**. The score is in `daily_report/sleep` (`sleep_score`, with `segment_details[]` carrying `bedtime` and `duration`).
7. **Keys seen:** `heart_rate` (`type` always 0), `calories`, `steps` (`steps`, `distance`, `calories`), `stress`, `spo2`, `intensity` (only `time`), `valid_stand` (`start_time`, `end_time`), `resting_heart_rate`, `vitality`, `training_load` (the last three keyed by `date_time` at UTC midnight), `single_heart_rate`, `single_spo2`, `single_stress`, `weight` (manual source), `body_momentum` and `light_sensitivity_value`. Daily tags: `daily_report`, `daily_mark` (`has_data` flags) and `daily_fitness/goal`.
8. **Calories:** the day's `daily_report/calories` equals the sum of that day's per-minute `calories` rows (261 of 261 days).
9. **Sport codes:** see §6.3. `proto_type` was 22 for walking and climbing, 8 for the rest.
10. **Time zones:** every sleep and sport row has `timezone`; per-minute rows never do.
11. A few band rows carry a 2000-12-31 date (the band before its clock was set). The importer's earliest-date bound drops them.
