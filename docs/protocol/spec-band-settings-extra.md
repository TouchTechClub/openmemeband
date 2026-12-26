# Workout heart-rate alert, night mode, wrist, restart/reset/unpair, heart-rate broadcast, wear mode, Vitality reminders, capability words, phone-usage requests

OpenMemeBand's code: `protocol/.../features/DeviceSettings.kt` (`SettingKind.NIGHT_MODE`, `NightModeSettings`, `WorkoutHeartRateAlert`, `DeviceSettings.eraseAndUnpair`, `SettingKind.WEAR_MODE`, `WearMode`, `SettingKind.VITALITY_REMINDER`, `VitalityReminders`), `protocol/.../features/BandCapabilities.kt`, `protocol/.../features/Incoming.kt` (`PhoneUsageRequest`), `features/BandSettingsSync.kt` and `features/BandSupport.kt`.

## Summary

| Feature | Command | Band 10 (firmware 3.2.7) |
|---|---|---|
| Workout high-HR alert | Health.8 field 6 `{1 on, 2 bpm}`, through the 8/10 read and 8/11 write | Not offered: the band's Health.8 has no field 6 |
| Night mode | 2/10 read, 2/11 write, System.23 `{1 mode, 2 start, 3 end}` | Refused: the band rejects 2/10 |
| Wrist (left/right) | No command known | — |
| Restart | No command known | — |
| Factory reset = unpair | 2/0, System.1 = 1 ("erase all") | Not yet confirmed on hardware |
| Heart-rate broadcast | No command known; a switch on the band | — |
| Wear mode | 2/14 read, 2/15 write, System.35 field 3; band push 2/42 (§6) | Not yet confirmed on hardware: the band pushes 2/42, the read and write are untried |
| Vitality reminders | 8/35 read, 8/36 write, Health.14 (§7) | Not yet confirmed on hardware |
| Phone-usage requests | 23/17, 23/18 band → phone, no reply (§9) | Not supported; no reply is expected |

Wear mode and Vitality reminders each have a bit in the login capability words (§8). The other features here have none. Read the setting, and hide it when the band refuses the read or stays silent.

**Capability word.** A test Band 10 reports `0xf7efff3f`. Only bits `0x40` (MIUI SOS), `0x80` (course schedule), `0x100000` (unknown) and `0x8000000` (track navigation) are clear. The always-on display bit `0x10000` is set, yet the band refuses 2/65 ([spec-display-layout.md](spec-display-layout.md) §1), so the word over-reports. See §8.

## 1. Workout high heart-rate alert (Health.8 field 6)

The heart-rate settings are read with 8/10 and written with 8/11. They are one message, Health.8. Read it, patch only the field that changed, and write the whole message back.

Health.8 (OpenMemeBand's `HeartRateSettings`):

| Field | Type | Meaning |
|---|---|---|
| 1 | enum 0/1 | Disabled |
| 2 | uint32 | Interval |
| 3 | bool | Resting high alert on |
| 4 | uint32 | Resting high threshold |
| 5 | message | Advanced sleep monitoring |
| **6** | **`{1 bool on, 2 uint32 bpm}`** | **Workout high-HR alert** |
| 7 | bool | Unknown |
| 8 | `{1 bool on, 2 uint32 bpm}` | Low alert |
| 9, 10, 11 | enum | Sleep breathing quality, irregular rhythm, sleep respiratory rate |

- A band that has the workout alert sends field 6 in its 8/10 reply. When field 6 is missing, the band doesn't offer it.
- Thresholds: 160–200 bpm. When field 6 has no value, use 160.
- Writes patch only 6.1 and 6.2 and keep any other bytes inside field 6.

**On the Band 10:** the reply has no field 6, so the band doesn't offer this alert. OpenMemeBand removed the switch in 0.0.21-alpha2. The encoder stays.

## 2. Night mode (System.23, 2/10 and 2/11)

2/10 with no body reads System.23. 2/11 with System.23 writes it. Night mode lowers the screen brightness.

System.23:

| Field | Type | Meaning |
|---|---|---|
| 1 | enum {1, 2, 3} | 1 = off, 2 = sunset to sunrise, 3 = scheduled. Only 1–3 are valid |
| 2 | HourMinute `{1 hour, 2 minute}` | Start |
| 3 | HourMinute | End |

- Defaults when the band sends no times: 19:30–06:30 for sunset mode, 22:00–07:00 otherwise.
- How the band learns sunset times is not known. A client that sends no location should offer Off and Scheduled, and show "Sunset" only when the band is already set to it.
- Writes patch fields 1–3 into the band's own bytes.

**On the Band 10:** the band refuses 2/10. Night mode is not supported. OpenMemeBand removed the card in 0.0.21-alpha2. `SettingKind.NIGHT_MODE(2, 10, 11, 4, 23)` and its encoder stay.

## 3. Wrist (left or right)

No command is known for the wrist side on these bands.

- The wearing-mode message System.35 has fields 1–10. Fields 1–3 are known: notification options, DND sync and wearing mode (§6). Field 9 is the update settings (download over Wi-Fi only, update when idle). Fields 4–8 and 10 aren't used by OpenMemeBand, and none of them is known to be the wrist side. Don't guess.
- The Band 10's wrist is set on the band, if it has the option at all.

## 4. Restart, factory reset, unpair

**Erase and unpair (2/0, System.1 = 1).**

```
Command { 1: 2, 2: 0, 4: System { 1: 1 } }
```

- System.1 is a bare enum. 1 = "erase all" is the only known value.
- The band sends no answer. Send it, then remove the Android bond.
- Unpairing a band is a factory reset of it.
- Effect: the band erases everything, including its binding. The auth key the phone holds stops working. Re-pairing needs Mi Fitness, and then a new key for OpenMemeBand (see [pairing-and-auth.md](pairing-and-auth.md)). Not yet confirmed on hardware.

OpenMemeBand: Band tab → last row "Erase and unpair band". It opens a sheet that spells out what is lost, and the button only works once the user types "ERASE". The app sends 2/0, waits 2 s, switches the background connection off and clears the saved key. It can't remove the Android bond (that is a hidden API), so it asks the user to forget the band in Android's Bluetooth settings.

**Restart: no command known.**
- No other value of System.1 is known. **Don't probe them**: an unknown "reset" value could erase the band.
- Command type 13, subtype 0 with `Command.15 = {1: mode}` switches a debug/factory-test service between modes (Normal / Debug / Factory). "Factory" looks like a manufacturing test mode. **Never send it.**

## 5. Heart-rate broadcast

- No phone command is known for it.
- Xiaomi's Band 10 product page and FAQ say the band can broadcast real-time heart rate over BLE to devices that support the standard heart-rate profile, and that it must be turned on manually on the band. Where the switch sits in the band's menus isn't documented there.

## 6. Wear mode (System.34 and System.35, 2/14 and 2/15)

Where the band is worn: on the wrist, in a shoe clip or on a necklace. All four commands are System (type 2, `Command.4`).

| Command | Direction | Body |
|---|---|---|
| 2/14 | P→B | `System{34: MiscSettingGet{1: 4}}`. Field 1 is a bitmask: bit k asks for MiscSettingSet field k+1. 4 (bit 2) asks for field 3, the wearing mode; 2 asks for field 2, DND sync ([spec-notifications-calls-find.md](spec-notifications-calls-find.md) §5.2); 1 asks for field 1, the notification options; 256 asks for field 9, the update settings. OR-ing bits to read several at once is not yet confirmed on hardware |
| 2/14 | B→P | `System{35: MiscSettingSet{3: WearingMode{1: mode}}}` |
| 2/15 | P→B | `System{35: MiscSettingSet{3: WearingMode{1: mode}}}`, with no other MiscSettingSet field |
| 2/42 | B→P | The same MiscSettingSet, when the mode is changed on the band. No reply ([spec-weather-music-schedule.md](spec-weather-music-schedule.md) §4.1) |

WearingMode field 1 (enum): 0 = wrist, 1 = shoe clip, 2 = necklace. 3 is also valid on the wire; its meaning is not known. Show a 3 as it is ("Other") and don't write it back unless the user picks a mode.

WearingMode field 2 is a power-mode sub-message `{1 mode enum 0–2, 2 uint64 features off in that mode}`, sent by dual-core watches. Bands aren't expected to send it. The write never carries it.

- **Capability bits** (§8): wear mode exists when the first word has `0x400` **or** the third word has `0x4000000` (necklace mode). When both are clear, don't send 2/14.
- **Necklace bands.** When the third word has `0x4000000`, offer wrist and necklace only: such a band has no shoe clip mode.
- MiscSettingSet carries other settings too: field 1 notification options, field 2 DND sync ([spec-weather-music-schedule.md](spec-weather-music-schedule.md) §4.1). Write field 3 alone and never echo the other fields back.
- A 2/14 reply without field 3 doesn't answer the read.
- A refusal is a status-only reply (`Command.100` = 1), as for the other settings. The band answers 2/15 with an echo or a status; read again with 2/14 to see what it kept.

This matches what Mi Fitness sends: the same 2/14 body, a fresh 2/15 with field 3 alone, and 2/42 handled as a change made on the band.

**On the Band 10:** the first word's bit `0x400` is set, and the band sends 2/42 with mode 0 (wrist) after login. Whether it sends a third word, and its necklace bit, is not known yet. 2/14 and 2/15 are **not yet confirmed on hardware**.

OpenMemeBand (`SettingKind.WEAR_MODE`, `WearMode`, `WearMode.options`, `BandCapabilities.wearMode`): the card "Where you wear it" on Display & lock. The first 2/14 is sent only when that page is opened; once the band has answered, it's read at connect like the other settings. Until then the page shows the mode from 2/42, read-only. On a band with the necklace bit the shoe clip choice is hidden; a mode with no known name shows as "Other (n)" while it's current.

## 7. Vitality reminders (Health.14, 8/35 and 8/36)

8/35 with no body reads Health.14. 8/36 with Health.14 writes it. Health is `Command.10`.

Health.14:

| Field | Type | Meaning |
|---|---|---|
| 1 | bool | 7-day reminder: the band tells you when the 7-day Vitality score reaches a new stage |
| 2 | bool | Daily limit reminder: the band tells you when today's points reach the most a day can add |

- **Capability bit** `0x1000` (§8). When it's clear, don't send 8/35.
- Read, patch fields 1 and 2, and write the whole message back, keeping fields you don't know.
- The Vitality score itself comes in the activity files ([spec-hrv-vo2-load.md](spec-hrv-vo2-load.md) §7).

**On the Band 10:** the capability bit is set. 8/35 and 8/36 are **not yet confirmed on hardware**.

OpenMemeBand (`SettingKind.VITALITY_REMINDER`, `VitalityReminders`): the row "Vitality reminders" under Band health tracking → Reminders & schedules, with both switches in a sheet. The first 8/35 is sent only when that page is opened, as for wear mode (§6).

## 8. Capability words

The band sends up to three capability words in its login confirmation ([pairing-and-auth.md](pairing-and-auth.md) §1): DeviceConfirm field 2 (uint32, "the capability word" below), field 3 (uint32, the second word) and field 4 (uint64, the third word). A band may leave out the second and third. Each bit stands for one feature.

- **A set bit over-reports.** A test Band 10 (`0xf7efff3f`) sets the always-on display bit but refuses 2/65 ([spec-display-layout.md](spec-display-layout.md) §1), and sets the fall-detection bit `0x8000` without having fall detection ([spec-sos-todo-cycle.md](spec-sos-todo-cycle.md) §1). A set bit is only a hint: the band still has to answer the read.
- **A clear bit is reliable.** The band doesn't have the feature: hide it and don't send its read.
- When a band sends no word, go by its answers alone.

Bits that gate a setting or page:

| Bit | Feature | Commands | Band 10 (`0xf7efff3f`) |
|---|---|---|---|
| `0x20` | The band keeps a week of sleep results, not one day | 8/41 ([spec-sleep-to-band.md](spec-sleep-to-band.md)) | set |
| `0x400` | Wear mode | 2/14, 2/15 (§6) | set |
| `0x800` | Vibration patterns | 2/46–2/61 ([spec-vibration.md](spec-vibration.md) §1) | set |
| `0x1000` | Vitality reminders | 8/35, 8/36 (§7) | set |
| `0x2000` | Goal-reached alert | 8/21, 8/22, Health.13 `{1 enabled bool}` | set |
| `0x10000` | Always-on display | 2/65, 2/66 ([spec-display-layout.md](spec-display-layout.md) §1) | set, but 2/65 is refused |
| `0x20000` | Tasks keep a done state | 17/14 list ([spec-sos-todo-cycle.md](spec-sos-todo-cycle.md) §2) | set |

Second word (DeviceConfirm field 3):

| Bit | Feature | Commands | Band 10 |
|---|---|---|---|
| `0x400000` | Face events: the band reports faces switched, deleted or changed on the band | 4/15 ([spec-watchfaces-apps.md](spec-watchfaces-apps.md) §1.8) | not known yet |

This bit doesn't hide anything. Without it, OpenMemeBand reads the whole face list again when the faces page opens.

Third word (DeviceConfirm field 4):

| Bit | Feature | Commands | Band 10 |
|---|---|---|---|
| `0x4000000` | Necklace wear mode, and no shoe clip mode | 2/14, 2/15 (§6) | not known yet |

Wear mode is the one feature with two bits: it's ruled out only when the first word's `0x400` and the third word's `0x4000000` are both clear.

OpenMemeBand keeps the bit-to-feature table in `BandCapabilities.FEATURE_BITS`, with the wear mode rule in `BandCapabilities.rulesOut`. The log shows all three words. When the word from the last login has a clear bit, `BandSupport` remembers the feature as not offered for that band, and no read is sent. A set bit changes nothing: the feature still shows only after the band answers. Bit `0x20000` decides how the task list behaves rather than whether it shows.

## 9. Phone-usage requests (23/17, 23/18)

Type 23 is the interconnection service; its body is `Command.25`.

| Command | Direction | Body | Meaning |
|---|---|---|---|
| 23/17 | B→P | none | Start sending phone-usage stats |
| 23/18 | B→P | none | Stop sending them |
| 23/19 | P→B | interconnection field 16 `{1 holding bool, 2 screen 0 off / 1 on / 2 unlocked, 3 foreground app, 4 holding state}`. The exact type and values of fields 3 and 4 are uncertain | The phone-usage push |

- The band uses these stats to judge when you fall asleep.
- Neither request gets a reply. Mi Fitness sends none either.
- OpenMemeBand recognises both (`Incoming.PhoneUsageRequest`), logs the first one of each run, and sends nothing. It doesn't send 23/19. So they no longer show under "Band messages not handled yet".
