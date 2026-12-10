# OpenMemeBand

An open-source Android companion app for the **Xiaomi Smart Band 10**. It talks to the band directly over Bluetooth and keeps your data on your phone.

> Status: alpha. Built and tested against one Band 10; expect rough edges. Other bands are not supported yet ([help add one](CONTRIBUTING.md#new-device-support)).

OpenMemeBand is an independent project. It is not made by, endorsed by or affiliated with Xiaomi.

<p>
  <img src="docs/screenshots/today.png" width="19%" alt="Today: daily goals, steps, heart rate and stress">
  <img src="docs/screenshots/trends.png" width="19%" alt="Trends: steps, resting heart rate, stress, training load and form">
  <img src="docs/screenshots/sleep.png" width="19%" alt="Sleep: score, stages through the night and HRV">
  <img src="docs/screenshots/workout.png" width="19%" alt="A workout: heart rate zones and training effect">
  <img src="docs/screenshots/band.png" width="19%" alt="Band: battery, alarms, watch face and band settings">
</p>

<p>
  <img src="docs/screenshots/navigate.png" width="100%" alt="Navigate band app: Google Maps turn-by-turn directions, 50 m green halo alert with traffic arc, and arrived screen">
</p>

## What it does

- **Phone alerts**: notifications with app icons, calls, find band and find phone, silent mode.
- **On the band**: weather, music control, alarms, tasks, world clocks, calendar and favourite contacts, watch faces and band apps.
- **Health**: activity, heart rate, sleep and workouts synced from the band, with trends such as training load, HRV and a daily readiness score.
- **Your data stays yours**: stored on the phone, with export to Health Connect and GPX/TCX, and import of a Mi Fitness personal-data export. No accounts, analytics or ads. Only three things go online: weather, which sends the place's coordinates (rounded to about 1 km) to [Open-Meteo](https://open-meteo.com); the update check, which downloads the latest release's details and APK from GitHub (once a day while the app is open; it can be turned off); and, only if you turn it on, the community face store at store.omb.touchtech.club, a website the app shows. It gets the IDs of the watch faces on your band, to show which store faces you have and which have updates, and a random ID the app made just for the store, so it can count one install and one like per phone. No account, name or health data goes with them ([details](docs/community-store.md#6-privacy)).
- **Band apps**: Navigate (turn-by-turn directions on the band) and QR codes, installed from the app.

## Install

Download `openmemeband-<version>.apk` from the [latest release](../../releases/latest) and open it on your phone.

### If Android says "App blocked to protect your device"

On many phones, Google Play Protect blocks apps opened from a browser, a messaging app or a file manager when they ask to read notifications, which OpenMemeBand needs in order to forward them to the band. The app isn't flagged as harmful, but the dialog has no way past it. Two ways around it:

- **Pause Play Protect for the install.** Open the Play Store, tap your profile picture → **Play Protect** → the settings icon, turn off **Scan apps with Play Protect**, install the APK, then turn it back on.
- **Install over adb** from a computer: `adb install openmemeband-<version>.apk`.

Updates are installed by the app itself, so this only comes up the first time.

### Stable and nightly

- **Stable**: the [latest release](../../releases/latest).
- **Nightly**: the [nightly pre-release](../../releases/tag/nightly), rebuilt nightly at midnight IST when new changes land on `main`. It may have bugs.

Both are the same app, so install either one and switch any time in Settings → Updates; your data and settings stay. Switching to Nightly updates straight away. Switching back to Stable keeps the nightly you have until the next release, because Android can't go back to an older version without erasing the app's data.

### Updates

The app updates itself: Settings → Updates checks GitHub, downloads the new APK, checks it and opens Android's install prompt. The first time, Android asks you to allow the app to install updates.

## Set up

1. Pair the band with Mi Fitness once, if you haven't already.
2. Install OpenMemeBand and follow its setup screens. It needs the band's auth key, which it reads from Mi Fitness's log export; the screens walk you through it.
3. After that, Mi Fitness and a Xiaomi account are no longer needed. Only one app can be connected to the band at a time, so close or uninstall Mi Fitness once OpenMemeBand is connected.

To move to a new phone or reinstall, use Settings → Data → **Back up** and **Restore**. The band isn't part of a backup, so set it up again afterwards.

## Docs

- [Band protocol and file formats](docs/protocol/README.md)
- [Contributing](CONTRIBUTING.md)

## Building

```
./gradlew :app:assembleDebug
```

See [CONTRIBUTING.md](CONTRIBUTING.md#development-setup) for tests and lint. The band apps under `bandapp/` are built with Node (`npm ci && npx aiot build` in each folder). To bundle Navigate and QR codes into the APK, copy their `.rpk` files to `app/build/generated/bandapps/bandapps/` as `omb-nav.rpk` and `omb-qr.rpk` first, as CI does. `FacePreviewTest` can also check sample watch faces from a local folder set in `OMB_SAMPLE_FACES`; they are never committed.

## Licence

[MIT](LICENSE). Fonts are under the SIL Open Font License ([licence](docs/licenses/fonts-OFL.txt)), the app's icons are Material Symbols by Google under the Apache License 2.0 ([licence](docs/licenses/material-symbols-Apache-2.0.txt)), and world clock city data comes partly from [GeoNames](https://www.geonames.org/) under CC BY 4.0 ([notice](docs/licenses/geonames-CC-BY-4.0.txt)). Xiaomi, Mi and Smart Band are trademarks of their owners and are used here only to say which device the app works with.
