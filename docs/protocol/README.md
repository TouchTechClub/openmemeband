# Band protocol and file formats

How OpenMemeBand talks to the Xiaomi Smart Band 10, and the file formats it reads and writes. These are notes by the people who build the app, kept so the code can point at them.

**Verification.** Each document says what is **confirmed on a Band 10** (seen on a real band) and what is **not yet confirmed on hardware**. Treat the second kind as a best guess and log what the band actually does.

**Notation used throughout.**
- `T/S` is a protobuf command: `Command.type = T`, `Command.subtype = S` (for example `2/46`).
- `System.N`, `Health.N` and so on are field N of the service body inside `Command`.
- P→B is phone to band, B→P is band to phone.
- Everything is little-endian unless stated otherwise.

## Connection and login

- [transport.md](transport.md): Bluetooth SPP connection, frame layout, session setup, login and encryption, battery, device info and clock.
- [pairing-and-auth.md](pairing-and-auth.md): binding vs per-connection auth, key derivation, the local bind exchange, and where the auth key appears in the Mi Fitness log export.

## Phone features

- [spec-notifications-calls-find.md](spec-notifications-calls-find.md): notifications, app icons, dismissal sync, calls and quick replies, find band, find phone, phone silent mode and DND.
- [spec-weather-music-schedule.md](spec-weather-music-schedule.md): weather, music control, alarms, the holiday calendar request, and the system and monitoring settings.
- [weather-providers.md](weather-providers.md): what the band needs from a weather provider, and which providers OpenMemeBand uses.
- [spec-calendar-contacts.md](spec-calendar-contacts.md): calendar events and favourite contacts.
- [spec-camera-remote.md](spec-camera-remote.md): the camera remote as a Bluetooth HID shutter (2/7, 2/8). The Band 10 doesn't offer it.
- [spec-vibration.md](spec-vibration.md): vibration patterns (2/46–2/61). The band picks a vibration per event category, not per app or contact.

## Health and activity data

- [spec-activity-sync.md](spec-activity-sync.md): how activity and health files are listed and fetched.
- [spec-activity-daily.md](spec-activity-daily.md): daily activity files: details, summary and manual samples.
- [spec-activity-sleep-workouts.md](spec-activity-sleep-workouts.md): sleep and workout files, and phone-assisted GPS.
- [sleep-score.md](sleep-score.md): sleep score on the Band 10.
- [spec-sleep-to-band.md](spec-sleep-to-band.md): sleep results, the sleep score and nightly HRV sent to the band (8/41, 8/113).
- [sport-types-and-hr-zones.md](sport-types-and-hr-zones.md): sport codes and names, GPS sports and heart-rate zones.
- [spec-hrv-vo2-load.md](spec-hrv-vo2-load.md): HRV, VO₂ max, training load, recovery time and related metrics.

## Faces, apps and display

- [spec-watchfaces-apps.md](spec-watchfaces-apps.md): watch faces (type 4) and quick apps (type 20).
- [spec-face-rpk-formats.md](spec-face-rpk-formats.md): the Band 10 face file (`.face` / `.bin`) and quick-app (`.rpk`) formats.
- [face-previews.md](face-previews.md): watch face previews without a network.
- [spec-display-layout.md](spec-display-layout.md): always-on display, app layout, app list, workout list and the button shortcut.

## Other band settings

- [spec-band-settings-extra.md](spec-band-settings-extra.md): wrist, workout heart-rate alert, night mode, erase/unpair, heart-rate broadcast, wear mode, Vitality reminders, the three capability words and which bits can be trusted, and the phone-usage requests (23/17, 23/18).
- [spec-sos-todo-cycle.md](spec-sos-todo-cycle.md): emergency SOS contacts, to-dos and cycle tracking.
- [spec-worldclock-reminders.md](spec-worldclock-reminders.md): world clocks, reminders and the 17/21 request.

## Your own data

- [spec-mi-fitness-export.md](spec-mi-fitness-export.md): the format of the personal-data export you can request for your own Mi Fitness account, for import into OpenMemeBand.
