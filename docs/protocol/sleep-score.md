# Sleep score (Band 10)

Why sleeps from a Band 10 arrive without a score, and how OpenMemeBand estimates one on the phone. The estimate is built to give the same score Mi Fitness shows for the same night.

The implementation is `protocol/.../activity/SleepScore.kt`, with tests in `SleepScoreTest.kt`. The app side is `app/.../health/SleepScores.kt`.

## 1. Does the band send a score?

- The **night-sleep file** (activity subtype 3, see [spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §2.1) carries scores: a total score in field 0, quality and duration sub-scores, and a "friendly" total in field 15 (v2 only). OpenMemeBand reads field 15, then field 0.
- The **Band 10 does not send that file.** On firmware 3.2.7 a test Band 10 only ever sent the all-day sleep file (subtype 8, v5, §2.6). The all-day file has no score. Its v4+ header has a "sleep quality" byte, but that is the quality of breathing during sleep (40–100, 0 = no value), not a score, and it read 0 on a test Band 10.
- So the band gives no score for its sleeps, and re-parsing stored files won't add one. Scores imported from a Mi Fitness export ([spec-mi-fitness-export.md](spec-mi-fitness-export.md)) are stored and shown as they are.

## 2. Where the inputs come from

The estimate uses the stored sleep session, which OpenMemeBand builds from the 0x10 summary and 0x11 stage packets inside the all-day sleep file ([spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §2.5):

| Input | Source |
|---|---|
| Deep, light, REM minutes | the session's stage minutes; with no stage minutes stored, the sum of its stage segments |
| Minutes awake | the session's awake minutes, or the sum of its awake segments |
| Wake-ups | awake stretches between the first and last time asleep in the stored stages. With no stages: 1 if there are any minutes awake, else 0. |
| Bedtime | session start, in the session's own local time (the file's zone offset) |
| Stage at the end | the last stored stage that is not "out of bed" |
| Previous bedtime | the earliest bedtime among the stored sleeps of 3 h or more (naps excluded) that ended on the day before this one ended |

Each night is scored on its own. Naps get no score.

## 3. The points table

Only sleeps with at least **180 min asleep** are scored. Asleep means deep + light + REM. A sleep with no stage breakdown gets no score.

The stage shares are whole percentages of time asleep that add up to 100: take each share, truncate it, and hand the missing points to the largest remainders.

| Part | Rule | Points |
|---|---|---|
| Deep share | <6 % / 6–10 / 11–20 / 21–60 / >60 | 9 / 14 / 19 / **24** / 19 |
| Light share | ≤55 % / 56–65 / >65 | **12** / 9 / 6 |
| REM share | ≤10 % / 11–20 / 21–25 / 26–35 / >35 | 20 / 22 / **24** / 22 / 20 |
| Bedtime (local, hours after midnight; each bound inclusive) | ≤1 / ≤2 / ≤3 / ≤9 / ≤18 / ≤20 / ≤22 / ≤23 / later | 13 / 10 / 7 / 4 / 14 / 16 / 17 / **19** / 16 |
| Wake-ups | 0 / 1 / 2 / 3 / 4 / 5 / 6+ | **7** / 4 / 0 / −4 / −6 / −8 / −10 |
| Stage at the end of the sleep | REM / deep / anything else | **4.5** / 2.5 / 3.5 |
| Regularity: \|bedtime − previous bedtime − 24 h\| | <26 min / <31 / <36 / <41 / <46 / <51 / <56 / <61 / more | **9.5** / 8.5 / 7.5 / 6.5 / 5.5 / 4.5 / 3.5 / 2.5 / 1.5 |
| Regularity with no previous night | | 5.5 |
| Minutes awake | ≤30 / 31–40 / 41–50 / 51–60 / >60 | **0** / −4 / −6 / −8 / −10 |

The REM row was revised in December 2026 (it used to be 14 / 19 / 24 / 19 / 14 with the cut-off at 30 %). The new row has not yet been checked against a score Mi Fitness showed for the same night.

Bedtime is measured in hours and minutes (23:30 is 23.5). The best values (bold) add up to exactly 100. The sum is then multiplied by a duration factor, and the result is truncated to a whole number and kept within 0–100:

| Time asleep | Factor |
|---|---|
| under 420 min (7 h) | 1 − (420 − minutes) / 750 |
| 420–540 | 1.00 |
| 541–600 | 0.97 |
| 601–720 | 0.94 |
| over 720 | 0.91 |

## 4. Worked example

The night in [spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md) §8.1 (a made-up file): 435 min asleep, 95 deep, 270 light, 70 REM, 5 min awake, one wake-up, bed at 23:10 local, ending in light sleep, no previous night.

| Part | Value | Points |
|---|---|---|
| Deep share | 22 % | 24 |
| Light share | 62 % | 9 |
| REM share | 16 % | 22 |
| Bedtime | 23.17 h | 16 |
| Wake-ups | 1 | 4 |
| Stage at the end | light | 3.5 |
| Regularity | no previous night | 5.5 |
| Minutes awake | 5 | 0 |
| **Sum** | | **84** |

435 min asleep gives a factor of 1.00, so the score is **84**. (The band's own night file for this made-up night says 82.)

## 5. In the app

- `health/SleepScores.kt` uses the band's or an imported score when there is one, otherwise the estimate (`NightScore.estimated = true`). Naps and sleeps under 3 h get no score.
- The Sleep screen labels an estimated score "est. score" and explains it in a footnote. In the Earlier list, estimated scores have an outlined pill. In Trends the average chip says "(est.)".
