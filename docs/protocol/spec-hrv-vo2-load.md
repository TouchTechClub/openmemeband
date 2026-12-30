# HRV, VO₂ max, training load and related metrics (Band 10)

What the Xiaomi Smart Band 10 (M2459B1, firmware 3.2.7) records and sends for HRV, VO₂ max, training load, recovery time, training effect and Vitality, and what OpenMemeBand computes on the phone where the band gives no number.

Related specs: [spec-activity-sync.md](spec-activity-sync.md), [spec-activity-daily.md](spec-activity-daily.md), [spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) and [spec-mi-fitness-export.md](spec-mi-fitness-export.md).

Verification labels:

- **Confirmed on a Band 10**: seen on a test band, in OpenMemeBand's logs or through its parsers.
- **Not yet confirmed on hardware**: the format is known, but it has not been seen on a test Band 10.

Notation follows the other specs. `daily/0/1 v5` means type daily, subtype 0, detail type 1, version 5. "Slot n" is a daily-summary slot ([spec-activity-daily.md](spec-activity-daily.md) §3.2). "Field n" is a workout-summary field ID ([spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §3.2).

---

## 0. At a glance

| Metric | Where the band puts it | Computed by | OpenMemeBand | Mi Fitness export key |
|---|---|---|---|---|
| **HRV** | Up to all-day sleep v5 (the Band 10): no HRV number in any file, only raw **RR intervals** (sleep-algorithm packet `0x01`) inside `daily/8/1 v5`. All-day sleep **v6** (Band 11) adds the band's own night HRV summary and an HRV series (§2.1). | **OpenMemeBand** (nightly RMSSD, §8.3); band on v6 | RMSSD stored per night, shown, exported to Health Connect. The v6 summary and baseline are stored on the sleep row and shown in the Sleep view. | none |
| **VO₂ max** | Workout summary field 27 (u8, mL/kg/min) and field 109 (level), only in the run, walk, cycling and treadmill families. Also slot 4 of the user-profile file `daily/5`, which the band does not list. | Band (per workout) | Stored and shown when valid, with a level (§3.2) | `vo2_max`; `vo2_max`, `vo2_max_level` in sport rows |
| **Training load (day / 7-day)** | Daily summary slots 21 (day), 22 (7 days), 23 (level 0–4), from v4 | Band | Stored and shown | `training_load` |
| **Training load (per workout)** | Workout field 110 (u16), 111 (level) | Band | Stored and shown | `train_load`, `train_load_level` in sport rows |
| **Recovery time** | Daily slot 14 (u16, hours, from v2); workout field 29 (u16, hours) | Band | Stored and shown | `recover_time` in sport rows |
| **Training effect** | Workout fields 25 aerobic (f32), 26 anaerobic (f32), 107 and 108 (levels), 163 and 164 "top" TE (newer versions) | Band | Stored and shown, with a level (§6) | `train_effect`, `anaerobic_train_effect` in sport rows |
| **Vitality** (PAI-like) | Daily slots 24–29 (from v5); workout field 117 (points gained) | Band | Stored and shown | `vitality` |
| **Form / fitness / fatigue (TSB, CTL, ATL, TSS)** | Daily slots 30–33, **v6 only** | Band | Parsed and stored if they ever arrive. The Band 10 sends v5, so they don't. | `physical_fitness_status` |
| **Fitness / fatigue / form** | — | **OpenMemeBand** (Banister model, §8.3) | Shown in Trends | — |
| **Fitness state** (7-day vs 28-day load) | — | **OpenMemeBand** (ACWR, §8.3) | Shown in Trends | — |
| **HR recovery after a workout** | All-day readings of the hour after the workout, plus the sport detail type 3 file where there is one | Band / phone | Shown on the workout and under Health alerts | — |

Every one of these numbers except HRV on the Band 10 (all-day sleep v5) and OpenMemeBand's fitness/fatigue/form is **computed on the band** and arrives in files the phone already fetches.

---

## 1. What a test Band 10 sends

From OpenMemeBand's logs over many syncs:

| File kind | type/subtype/detail | Version | Notes |
|---|---|---|---|
| daily details | daily/0/0 | v4 | — |
| daily summary | daily/0/1 | **v5** | Every copy is **69 bytes** = 8 + 4 validity + **53 body** + 4 CRC (**Confirmed on a Band 10**) |
| sleep details | daily/8/1 | v5 | HR/SpO₂/snore flags at validity bit 8 (expected for v5) |
| workout summary | sport/8/1 (FreeTraining family; sport code 308, strength training) | **v10** | The FreeTraining v10 field list fits with no bytes left over (**Confirmed on a Band 10**) |
| workout details | sport/8/0 | v3 | — |

- No parse failures. The band listed no other kinds: no user profile (`daily/5`), no abnormal record (`daily/9`), no night-sleep report (`daily/3`), no nap file (`daily/2`) and no heart-rate recovery file (sport detail 3). OpenMemeBand logs each list before it filters out profiles, so a profile file would have shown up.
- Which training slots and fields the band marks valid is logged as a census line (§8.2), validity only.

---

## 2. HRV

### 2.1 What the band records

- **Up to all-day sleep v5, no file carries an HRV value** (RMSSD, SDNN or a score): not the daily details, daily summary, manual samples, sleep or workout files. This is the Band 10's case.
- **All-day sleep v6** (sent by the Band 11) carries the band's own HRV for the night: a header summary with average, standard deviation, median, lower, middle and upper percentiles, min, max, the time it was computed and a **baseline range** (baseline min and max), plus an HRV series (u16 per sample) ([spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §2.4). How the band computes it is not known, so it is labelled as the band's HRV, not as RMSSD; the unit is probably ms. The layout is **Not yet confirmed on hardware**. OpenMemeBand stores the summary and personal baseline on the sleep row (schema 6, backfilled from stored raw files) and displays them in the Sleep view.
- **The all-day sleep file carries raw RR intervals.** Inside `daily/8` (v5 on the Band 10), after the HR, SpO₂ and snore series, the band appends raw sleep-algorithm packets ([spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §2.5). Packet type **`0x01`** holds RR intervals:
  - The payload is a list of **u8, one per beat, in 10 ms units**, so 0–2.55 s at 10 ms resolution.
  - The packet header's u64 timestamp is in **nanoseconds** for this type. It marks roughly the start of a group of beats.
  - The band collects RR intervals in **groups of about 10 minutes**, one packet per group. The header time can jitter or drift by several seconds against the sum of the intervals. Keep a running "last beat" clock across packets, and resync to the header time when the two differ by more than about 30 s.
  - Type `0x0A` packets in the same stream hold breathing rate, motion, a noisy-PPG flag and a quality value per record (10-minute windows). They can help pick clean RR stretches.
- **Presence is Confirmed on a Band 10.** `0x01` packets appear every night, with hours of beats per night. Whether the header times are always Unix nanoseconds on the Band 10 is **Not yet confirmed on hardware**; OpenMemeBand picks the unit (ns, µs, ms or s) by magnitude.
- **Band settings.** RR collection may depend on **advanced sleep monitoring** (`Health.8.5.1`), and maybe on **breathing score** (`Health.8.9`) or **sleep respiratory rate** (`Health.8.11`). **Not yet confirmed on hardware.**
- **Live RR**: the realtime stream (8/45–47) gives bpm only, so there is no live RR over the protobuf channel.
- The band's per-minute **body energy** (daily details G5) is the band's own score. It is not an HRV value.

### 2.2 Export

The Mi Fitness export has no HRV key. Imported history cannot fill HRV.

---

## 3. VO₂ max

### 3.1 What the band records

- **Workout summary field 27** (u8, mL/kg/min) and **field 109** (u8, level). The field exists only in these layout families:

  | Family (file subtype) | Field 27 present |
  |---|---|
  | OutdoorStep (22): outdoor run, walk, hike, trail run | v1+ (109 from v2) |
  | OutdoorNoStep (23): outdoor cycling and similar | v1+ (109 from v2) |
  | IndoorRun (3): treadmill | v1+ (109 from v7) |
  | IndoorBiking (7) | v7+ |
  | Old OutdoorSport (1, 2, 4, 5) and OutdoorBiking / Hiking (6, 15) | v1+ |
  | FreeTraining (8), HIIT (16), Rowing (13), Elliptical (11), Yoga (12), Rope (14), Swimming (9, 10) | **never** |

  So a strength workout (FreeTraining v10) can never carry VO₂ max (**Confirmed on a Band 10**: the v10 field list has no field 27).
- Whether the Band 10 fills field 27 at all, and for which sports, is **Not yet confirmed on hardware**.
- **User-profile file (`daily/5`)** is a one-dimensional record:

  | Slot | Field | Size | From version |
  |---|---|---|---|
  | 0 | height | 1 byte | 1 |
  | 1 | weight | 4-byte float | 1 |
  | 2 | birth date | 4 bytes | 1 |
  | 3 | gender | 1 byte | 1 |
  | 4 | **VO₂ max** | 1 byte | 1 |
  | 5 | max HR | 2 bytes | 1 |
  | 6 | historic min HR | 1 byte | 1 |
  | 7 | historic max HR | 2 bytes | 1 |
  | 8 | calorie goal | 2 bytes | 1 |
  | 9 | step goal | 2 bytes | 1 |
  | 10 | **maximal MET** | 4-byte float | 2 |
  | 11 | stand goal | 1 byte | 3 |
  | 12 | sleep goal | 2 bytes | 3 |
  | 13 | intensity-minutes goal | 2 bytes | 4 |

  The validity bitmap is 2 bytes for v1–v4 ([spec-activity-sync.md](spec-activity-sync.md) §5.1). This would be the band's current VO₂ max, but a test Band 10 has never listed the file, and OpenMemeBand does not request it.
- Whether the Band 10 has a VO₂ max screen is **Not yet confirmed on hardware**.

### 3.2 VO₂ max level

- When field 109 is set (non-zero), use the band's level.
- OpenMemeBand also rates a VO₂ max value against standard sex- and age-banded norms: the Cooper Institute's 40th, 60th, 80th and 95th percentiles as reprinted in ACSM's *Guidelines for Exercise Testing and Prescription*. Below the 40th percentile is "poor", then fair, good, excellent and superior. Rows cover ages 20–29 to 70–79; other ages use the nearest row (`Training.vo2Rating`).

### 3.3 Export

- `hlth_center_fitness_data`, key `vo2_max`: `time`, `vo2_max` (mL/kg/min), `vo2_max_level`. OpenMemeBand imports it into a separate VO₂ max table.
- `hlth_center_sport_record` JSON: `vo2_max` and `vo2_max_level` per workout. Imported with the workout.

---

## 4. Training load

### 4.1 Daily and 7-day load (daily summary)

| Slot | Size | Meaning | From |
|---|---|---|---|
| 21 | u16 | Today's training load | v4 |
| 22 | u16 | Training load over the last 7 days | v4 |
| 23 | u8 | Level: 0 unknown, 1 low, 2 optimal, 3 high, 4 very high | v4 |

- The Band 10 sends v5, which includes these slots. The layout is **Confirmed on a Band 10** (69-byte files, parser in step).
- **Units**: the band's own load points. The model behind them is not documented by the band.
- **No optimal range is sent**, only the level. Show the band's level, with no range.
- The **daily summary is rewritten during the day.** Today's file is listed and fetched again on every sync, so slots 21–23 are snapshots taken when the band last wrote them. Keep the newest copy per day.

### 4.2 Per-workout load

- Workout field **110** (u16, load) and **111** (u8, level). In FreeTraining both exist from v7, so they are present in the Band 10's v10 files (**Confirmed on a Band 10**, layout). They are also in every other family from various versions.

### 4.3 Form, fitness and fatigue (v6 only)

- Daily summary **v6** adds the band's own fitness/fatigue model: slot 30 **TSB** (**i16**, training stress balance or "form": fitness minus fatigue, hence signed), slot 31 **CTL** (u16, chronic training load or "fitness"), slot 32 **ATL** (u16, acute training load or "fatigue") and slot 33 **TSS** (u16, training stress score). Slot 31 is a load value, not a level code. This is the same kind of model as OpenMemeBand's own (§8.3), worked out on the band.
- No v6 file has been seen yet, so the values are **Not yet confirmed on hardware**.
- **The Band 10 sends v5, so none of this arrives** (**Confirmed on a Band 10**, version). A firmware update could switch to v6. OpenMemeBand's parser already sizes v6 correctly and stores slots 30–33.

### 4.4 Export

- `hlth_center_fitness_data`, key `training_load`, one row per day keyed by `date_time` (UTC midnight): `current_day_train_load`, `current_train_load_level`, `wtl_sum` (7-day load), plus optimal-range and overreaching fields that are expected to be empty for a Band 10. OpenMemeBand imports it.
- Sport rows: `train_load` and `train_load_level`. Both imported.
- Key `physical_fitness_status` carries `physical_fitness_status`, `physical_fitness_level`, `fatigue_level` and `training_stress`. Not expected for v5 firmware.

---

## 5. Recovery time

- **Workout field 29** (u16) is in every family, including FreeTraining v1+ (present in the Band 10's v10 layout). Unit: **hours**. It is the band's recommended recovery after that workout.
- **Daily summary slot 14** (u16, from v2). Hours. Most likely the **remaining** recovery time when the band wrote the summary (**Not yet confirmed on hardware**). For display, pair it with the time of the newest summary copy: "as of HH:MM".
- Export: sport `recover_time` (hours). There is no daily recovery key in the export.
- **Not the same thing:** the sport detail type 3 file is **heart-rate recovery** after a workout. Its layout, and what is shown without one, are in [spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §5a. Workout field 57 (f32, "HR recovery rate", HIIT family) is related. A test Band 10 has not listed a detail-3 file.

---

## 6. Training effect (aerobic / anaerobic)

| Field | Type | Meaning | FreeTraining from |
|---|---|---|---|
| 25 | f32 | Aerobic TE, 0.0–5.0 | v1 |
| 107 | u8 | Aerobic TE level | v7 |
| 26 | f32 | Anaerobic TE, 0.0–5.0 | v3 |
| 108 | u8 | Anaerobic TE level | v7 |
| 163 / 164 | f32 / u8 | "Top" (peak) TE and level | v11 |
| 152 | u8 | "Training experience" | v10 |
| 114 | u8 | Training period/status (enum, not mapped) | not in FreeTraining; OutdoorStep v3+, IndoorRun v8+ |
| 165 | u16 | "Training pressure" | v11 |
| 30–34 | u32 ×5 | Seconds in HR zones (extreme, anaerobic, aerobic, fat burn, warm-up) | v1 |
| 158–162 | u8 ×5 | Lower bpm bound of each zone | v11 |

- Computed by the **band**.
- **Levels** run 1–6: none, minor, maintaining, improving, highly improving, overreaching. OpenMemeBand uses the band's level when it is 1–6. When it is missing or 0, it takes the value's whole-number bucket: below 1.0 → 1, 1.x → 2, 2.x → 3, 3.x → 4, 4.x → 5, 5.0 → 6 (`Training.effectLevel`).
- Export: sport `train_effect` and `anaerobic_train_effect`. Both imported.

---

## 7. Vitality score (PAI-like)

- **Daily summary slots 24–29 (v5)**: 24, 25 and 26 are the low, medium and high-intensity points earned today (u8 each); 27 is the 7-day total (u16); 28 is the suggested activity type (0 none, 1 running); 29 is the suggested duration (u8, probably minutes). Layout **Confirmed on a Band 10** for v5.
- **Workout field 117** (u8): Vitality points earned in that workout (FreeTraining v8+, so present in the Band 10's v10 files).
- Computed by the **band**. It works like PAI (Personal Activity Intelligence, Nes et al. 2017): points earned from heart-rate activity over a rolling 7 days, with 100 as the weekly target.
- **Shown on the band**: a "Vitality score" face slot. The band setting is `Health.14` (8/35 get, 8/36 set: `{1 sevenDay bool, 2 dailyProgress bool}`), the Vitality reminders in [spec-band-settings-extra.md](spec-band-settings-extra.md) §7. **Not yet confirmed on hardware.**
- Export: `hlth_center_fitness_data` key `vitality`, one row per day: `latest_accumulated_vitality`, `daily_low_intensity_vitality`, `daily_medium_intensity_vitality`, `daily_high_intensity_vitality`, `suggested_activity_type`, `suggested_activity_duration`. OpenMemeBand imports it.

---

## 8. What OpenMemeBand does

### 8.1 Fields stored from the band

All of these are in files the phone already fetches, stores raw and parses. Because the raw bytes are kept, a schema change plus a re-parse backfills history without a sync.

- **Daily summary** (health store schema 2 added these columns): slot 14 recovery hours, slot 23 load level, slots 24, 25 and 26 separately, slots 28–29 (suggested activity), and v6 slots 30–33 (TSB signed, CTL, ATL, TSS; the columns keep their older names `fitness_status`, `fitness_level`, `fatigue_level` and `training_stress`), plus the time the newest copy arrived. Slots 21, 22 and 27 were stored before.
- **Workout summary** (schema 2): field 27 (VO₂ max, kept when 10–100) and 109 (level), field 29 (recovery hours), field 26 (anaerobic TE), fields 107 and 108 (TE levels), field 111 (load level) and field 117 (Vitality gain). Fields 25 (aerobic TE) and 110 (load) were stored before. HR-zone seconds (30–34), zone limits (158–162) and the zone method (91) are read from the stored summary file for the workout screen ([sport-types-and-hr-zones.md](sport-types-and-hr-zones.md) §4).
- **Health Connect**: `Vo2MaxRecord` from workout field 27, and `HeartRateVariabilityRmssdRecord` from the nightly RMSSD (§8.3). Training load, TE, recovery and Vitality have no Health Connect types; they stay in the app database.

### 8.2 Census logging (validity only, never values)

So it is possible to learn which metrics the Band 10 actually fills without logging health values, the parsers write one census line per file:

- **Daily summary**: which of slots 14 and 21–33 are valid, invalid, or absent in this version.
- **Workout summary**: the same for fields 25, 26, 27, 29, 107, 108, 109, 110, 111, 117 and 152.
- **All-day sleep**: the count of each packet type and, for `0x01`, the number of beats and their summed duration in minutes. No intervals or other values.

Any new file kind the band lists (a sport detail-3 file, `daily/5`, `daily/9`, `daily/2` or `daily/3`) shows up in the logged file list, and its raw bytes are kept.

### 8.3 Computed on the phone

**Nightly HRV (RMSSD).** The Band 10 gives no HRV number (all-day sleep v5), so OpenMemeBand computes one from the RR intervals in each all-day sleep file (`NightlyHrv`):

1. **Beat times.** Convert each u8 to ms (× 10). Place beats with a running clock that adds each interval, resynced to the packet header time when the two drift apart by more than 30 s (§2.1). Beats before the first usable header time are dropped.
2. **Range filter.** Keep intervals within 300–2000 ms (30–200 bpm). Anything else is a missed or split beat.
3. **Successive-change filter.** Drop a beat that differs from the beat before it by more than 20 % of that beat. Only beats that directly follow each other (within 100 ms of the expected time) are compared; after a gap the first beat is judged on its range alone.
4. **Asleep time only.** Only beats during light, deep, REM or plain "asleep" stages count. With no stages, the whole session counts.
5. **5-minute windows.** Cut the session into 5-minute windows from its start. A window counts when its clean beats span at least 60 % of it and give at least 50 successive differences. Its RMSSD uses only pairs of adjacent clean beats in the same window. RMSSD and the 5-minute short-term length follow the Task Force of the ESC and NASPE (1996).
6. **Night value.** The **median** of the window values, given at least 12 windows (an hour of clean data). The median is used because RMSSD across windows is right-skewed and some noisy windows (movement, a loose strap) cannot be spotted without per-window signal quality.
7. **Baseline.** With at least 14 nights, the usual range is the mean ± 1 SD of ln(RMSSD) over the nights, turned back into ms (Plews et al. 2013). A night is shown as below, within or above that range.

This is wrist pulse-rate variability (PPG), not ECG HRV, at the band's 10 ms resolution: fine for a nightly figure and its trend, not for a single short reading (Schäfer & Vagedes 2013).

**Fitness, fatigue and form.** The v5 summary has no fitness/fatigue slots, so OpenMemeBand computes them from daily load with the Banister impulse-response model in its usual form (Banister et al. 1975; Morton, Fitz-Clarke & Banister 1990) (`FitnessFatigue`):

- **Daily load** = the band's day load (slot 21; the largest value among that day's summary copies). For a day with no summary load, the sum of that day's workout loads (field 110). Days with no load count as 0, from the first day with a load.
- **Fitness** and **fatigue** are exponentially weighted averages of daily load with time constants of **42** and **7** days: each day, x += (load − x) × (1 − e^(−1/N)). Both start at 0.
- **Form** = fitness − fatigue.
- **Zone**, from form as a share of fitness (so it does not depend on the scale of the band's load points): above +20 % fresh / detraining, above +5 % fresh, from −10 % neutral, from −30 % building, below that overreaching. No zone while fitness is below 1, or before 42 days of history.

**Fitness state (7-day vs 28-day load).** OpenMemeBand also computes a rolling training state (`FitnessState`) from the same daily load series using the acute:chronic workload ratio (Gabbett 2016):

- **Acute load** = sum of daily load over the last **7** days; **chronic weekly average** = sum of daily load over the last **28** days divided by 4.
- **States**, from `acute ÷ chronic weekly average`: below **0.80** detraining, **0.80–1.05** maintaining, **1.05–1.30** productive, above **1.30** overreaching. No state is shown before 28 days of load history or when the 28-day total is below 28 load points, and the card stays hidden when no native band load is present.
- **Today is unfinished**, so it can raise the state but not lower it: while counting today would give a lower ratio, both windows end yesterday.

**HR recovery.** Shown over the hour after a workout, at 3, 5, 10, 30 and 60 minutes, without a rating. After moderate and heavy exercise the heart rate stays above its earlier level for up to an hour (Javorka et al. 2002). The best-studied value is the drop after 1 minute (Cole et al. 1999), but per-minute readings are too far apart for it, so it is shown only from a second-by-second recording. The headline is the drop after 5 minutes, which repeats better from test to test than the drop after 1 (Bosquet et al. 2008).

**Not computed:**

- **Training effect, recovery time and Vitality.** The band sends them. OpenMemeBand only fills in a missing training-effect level (§6).
- **VO₂ max.** Only the band's value (or an imported one) is shown.

---

## 9. Open questions about the band

1. Do the `0x01` RR packets depend on advanced sleep monitoring or breathing score?
2. Which of daily slots 14 and 21–29 and workout fields 25, 26, 27, 29, 110 and 117 does the Band 10 mark valid?
3. What does daily slot 14 mean: remaining recovery hours when written, or the latest workout's recommendation?
4. Does the Band 10 ever produce VO₂ max (field 27), and for which sports?
5. Will a firmware update move the daily summary to v6 (TSB, CTL, ATL and TSS slots)?
6. What are sleep packet type `0x0B` and workout field 114 (training status enum)?

---

## 10. References

- Task Force of the European Society of Cardiology and the North American Society of Pacing and Electrophysiology (1996). Heart rate variability: standards of measurement, physiological interpretation and clinical use. *Circulation* 93(5):1043–1065.
- Plews D. J., Laursen P. B., Stanley J., Kilding A. E., Buchheit M. (2013). Training adaptation and heart rate variability in elite endurance athletes: opening the door to effective monitoring. *Sports Medicine* 43(9):773–781.
- Schäfer A., Vagedes J. (2013). How accurate is pulse rate variability as an estimate of heart rate variability? *International Journal of Cardiology* 166(1):15–29.
- Banister E. W., Calvert T. W., Savage M. V., Bach T. (1975). A systems model of training for athletic performance. *Australian Journal of Sports Medicine* 7(3):57–61.
- Morton R. H., Fitz-Clarke J. R., Banister E. W. (1990). Modeling human performance in running. *Journal of Applied Physiology* 69(3):1171–1177.
- Gabbett T. J. (2016). The training—injury prevention paradox: should athletes be training smarter *and* harder? *British Journal of Sports Medicine* 50(5):273–280.
- American College of Sports Medicine. *ACSM's Guidelines for Exercise Testing and Prescription* (cardiorespiratory fitness norms from the Cooper Institute).
- Nes B. M., Gutvik C. R., Lavie C. J., Nauman J., Wisløff U. (2017). Personalized Activity Intelligence (PAI) for prevention of cardiovascular disease and promotion of physical activity. *American Journal of Medicine* 130(3):328–336.
- Cole C. R., Blackstone E. H., Pashkow F. J., Snader C. E., Lauer M. S. (1999). Heart-rate recovery immediately after exercise as a predictor of mortality. *New England Journal of Medicine* 341(18):1351–1357.
- Javorka M., Zila I., Balhárek T., Javorka K. (2002). Heart rate recovery after exercise: relations to heart rate variability and complexity. *Brazilian Journal of Medical and Biological Research* 35(8):991–1000.
- Bosquet L., Gamelin F. X., Berthoin S. (2008). Reliability of postexercise heart rate recovery. *International Journal of Sports Medicine* 29(3):238–243.
