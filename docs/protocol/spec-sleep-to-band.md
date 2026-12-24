# Sleep results and HRV on the band (8/41, 8/113)

How the phone sends recent sleep, the sleep score and nightly HRV to the band, for the band's own sleep screen. The Band 10 doesn't score sleep itself ([sleep-score.md](sleep-score.md) §1), so a score there has to come from the phone.

**Nothing here is confirmed on hardware yet**: not whether a band accepts the messages, not what it shows. §5 lists what to check.

Health is `Command.10`. Implementation: `BandSleep.kt` (messages), `BandSleepSource.kt` (which nights), `BandSleepSync.kt` (when to send).

## 1. Sleep results: 8/41

`Health.37 {1 repeated section}`, oldest first. One section per sleep:

| Field | Type | Meaning |
|---|---|---|
| 1 | message `{1 sint32}` | time zone offset in quarter hours |
| 2 | u32 | time asleep, s |
| 3 | u32 | fell asleep, Unix s |
| 4 | u32 | woke up, Unix s |
| 5 | u32 | average heart rate, bpm |
| 6 | u32 | average blood oxygen, % |
| 7.1 | u32 | time in bed, s |
| 7.2 | u32 | time to fall asleep, s |
| 7.3 | u32 | sleep score, 0–100 |
| 7.4 | u32 | sleep efficiency, % |
| 7.5 | u32 | breathing rate |

- 0 means "no value". OpenMemeBand has no breathing rate, so 7.5 is always 0.
- The score belongs to the day: every sleep that counts for a day carries the score of that day's main sleep.
- `Health.37` also has a field 2, a sleep type (chronotype). OpenMemeBand doesn't work one out and leaves it out.
- **How many days**: seven wake-up days, today included, when the first capability word has bit `0x20` ([spec-band-settings-extra.md](spec-band-settings-extra.md) §8), else today only. The Band 10 has the bit.

## 2. Nightly HRV: 8/113

`Health.89 {1 repeated night}`, newest first, up to 30 nights:

| Field | Type | Meaning |
|---|---|---|
| 1 | u32 | when the figure was worked out, Unix s |
| 2 | u32 | average |
| 3 | u32 | standard deviation |
| 4 | u32 | median |
| 5 / 6 / 7 | u32 | upper, middle and lower percentile |

Values are most likely ms. Which percentiles the band uses isn't known.

- **Bands with their own HRV** (all-day sleep v6, the Band 11): only the band's own summary goes back, unchanged. The app's RMSSD is on another scale and is never sent to such a band, nor mixed with its figures.
- **Other bands**: the night's RMSSD windows ([spec-hrv-vo2-load.md](spec-hrv-vo2-load.md) §8.3). Average and sample standard deviation of the windows, their median (the figure the app shows) as median and middle, and the quartiles as upper and lower. Field 1 is the end of the sleep. A night with too little clean data is left out.

## 3. Answers

An answer is read as a status (`Command.100`), 0 when it has none. 1 is "not supported".

## 4. When OpenMemeBand sends

"Send sleep score to the band" on the Sleep tracking page is **off by default** and kept per band. Switching it on sends at once.

- After each activity sync, a night goes out if the band hasn't had it, or if it changed since. A night leaving the seven-day window sends nothing.
- A sleep that ended less than 30 minutes ago waits: at night, the last sleep in the band's file may still be going on.
- 8/113 goes out only after 8/41 was accepted or left unanswered. The two are never sent together.
- What is about to go out is stored first, so the same nights are never repeated on their own, whatever happens to the link. "Send now" sends everything again.
- Status 1 switches it off and hides it for that band. For 8/113 it only stops the HRV.
- Two sends in a row that end with the link lost pause automatic sending until the user taps "Send now". A band that restarts because of a message looks like that.
- The log has counts and status codes, no values.

## 5. To check on hardware

1. Does the band answer 8/41 and 8/113, and with what status?
2. Does the score appear on its sleep screen, for last night and for earlier days?
3. Does a send wake the screen or vibrate?
4. Does the sleep screen look right for a day with a nap, and for a night without a score?
5. Does the HRV show anywhere?
