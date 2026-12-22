# OpenMemeBand

An open-source Android companion app for Xiaomi bands, built on the **Xiaomi Smart Band 10**. It talks to the band directly over Bluetooth and keeps your data on your phone.

> Status: alpha. Built and tested against one Band 10; expect rough edges. Users report that it mostly works on several other Xiaomi bands, but we haven't tested those ourselves (see [Supported devices](#supported-devices)).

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
- **Your data stays yours**: stored on the phone, with export to Health Connect and GPX/TCX/FIT, and import of a Mi Fitness personal-data export. No accounts, ads or tracking. Only four things go online: weather, which sends the place's coordinates (rounded to about 1 km) to [Open-Meteo](https://open-meteo.com); the update check, which downloads the latest release's details and APK from GitHub (once a day while the app is open; it can be turned off); only if you connect it, Strava, which gets your workouts through your own Strava API app; and, only if you turn it on, the community face store at store.omb.touchtech.club, which gets the IDs of the watch faces on your band and a random ID made just for the store. A later version will offer anonymous crash reports, only if you agree. See the [privacy policy](PRIVACY.md).
- **Band apps**: Navigate (turn-by-turn directions on the band) and QR codes, installed from the app.

## Supported devices

| Device | Tier | Notes |
|---|---|---|
| Xiaomi Smart Band 10 | Tested | The band the app is built and tested on |
| Xiaomi Smart Band 9 | Community-tested | |
| Xiaomi Smart Band 10 Pro | Community-tested | |
| Xiaomi Smart Band 11 | Community-tested | |
| Redmi Watch 5 Lite | Community-tested | Installing band apps (Navigate, QR codes) fails |
| Xiaomi Smart Band 8 Pro, 9 Pro | Untested | Likely to work |
| Redmi Watch 4, 5, 5 Active, 6, 6 Active, 6 Lite, Move | Untested | Likely to work |
| Xiaomi Watch S1 Pro, S3, S4, S4 41mm, S5 41mm, S5 46mm | Untested | Likely to work |
| Redmi Watch 3, 3 Active; Xiaomi Watch S1, S1 Active | Untested | May use an older connection protocol, which the app can't speak yet |
| Other Xiaomi wearables | Untested | Can be set up, with a warning that it's untested |
| Xiaomi Smart Band 7 Pro, 8, 8 Active, 9 Active, 11 Active; Mi Smart Band 4C; Redmi Smart Band 2, Redmi Smart Band Pro; Redmi Watch 2, 2 Lite; POCO Watch; Mi Watch (Color Sport), Mi Watch Lite | Not supported yet | They only connect over Bluetooth LE; the app connects over classic Bluetooth |
| Xiaomi Watch 5 | Not supported yet | It pairs with a code and no Xiaomi account, which the app can't do yet |
| Xiaomi Watch 2, 2 Pro | Not supported | Wear OS watches pair and connect in a different way |
| Xiaomi Smart Band 7; Mi Smart Band 6, 5 and older | Not supported | A different connection protocol |

- **Tested**: we have seen every feature the app shows work on this device.
- **Community-tested**: users told us the core features work. We haven't checked, and some features may be missing or behave differently.
- **Untested**: nobody has reported on it yet. The devices named above connect the same way as the Band 10, so they're likely to work.
- **Not supported (yet)**: the app can't connect to it. For the Bluetooth LE, Wear OS and Xiaomi Watch 5 devices above, and for the Band 7 and Mi Smart Band 6 and 5, setup says so instead of trying.

Features a device doesn't offer are hidden for it. To report how your device works, or to help move it up a tier, see [New device support](CONTRIBUTING.md#new-device-support). Describe your device in the issue and attach the app's logs: Settings → Diagnostics & developer → **Share logs**.

## Install

Download `openmemeband-<version>.apk` from the [latest release](../../releases/latest) and open it on your phone.

### If Android says "App blocked to protect your device"

On many phones, Google Play Protect blocks apps opened from a browser, a messaging app or a file manager when they ask to read notifications, which OpenMemeBand needs in order to forward them to the band. The app isn't flagged as harmful, but the dialog has no way past it. Two ways around it:

- **Pause Play Protect for the install.** Open the Play Store, tap your profile picture → **Play Protect** → the settings icon, turn off **Scan apps with Play Protect**, install the APK, then turn it back on.
- **Install over adb** from a computer: `adb install openmemeband-<version>.apk`.

Updates are installed by the app itself, so this only comes up the first time.

### Stable and nightly

- **Stable**: the [latest release](../../releases/latest).
- **Nightly**: the [nightly pre-release](../../releases/tag/nightly), rebuilt nightly at 12:23 AM IST when new changes land on `main`. It may have bugs.

Both are the same app, so install either one and switch any time in Settings → Updates; your data and settings stay. Switching to Nightly updates straight away. Switching back to Stable keeps the nightly you have until the next release, because Android can't go back to an older version without erasing the app's data.

### Updates

The app updates itself: Settings → Updates checks GitHub, downloads the new APK, checks it and opens Android's install prompt. The first time, Android asks you to allow the app to install updates.

## Set up

1. Pair the band with Mi Fitness once, if you haven't already.
2. Export the Mi Fitness log zip so OpenMemeBand can read your band's auth key (no root needed):
   - Open **Mi Fitness** → **Profile** → **About**
   - Tap the **Mi Fitness logo 10 times**
   - Tap **Share logs** and save the `.zip` file (usually saved under `Download/wearablelog/`, or share it to your file manager)
3. Install OpenMemeBand, pick your band, tap **Find in Mi Fitness logs**, and select that `.zip` file.
4. Close or uninstall Mi Fitness before connecting, since only one app can talk to the band at a time. After this, Mi Fitness and a Xiaomi account are no longer needed.

To move to a new phone or reinstall, use Settings → Data → **Back up** and **Restore**. The band isn't part of a backup, so set it up again afterwards.

## Docs

- [Band protocol and file formats](docs/protocol/README.md)
- [Contributing](CONTRIBUTING.md)
- [Privacy policy](PRIVACY.md)

## Building

```
./gradlew :app:assembleDebug
```

See [CONTRIBUTING.md](CONTRIBUTING.md#development-setup) for tests and lint. The band apps under `bandapp/` are built with Node (`npm ci --ignore-scripts && npx aiot build` in each folder). To bundle Navigate and QR codes into the APK, copy their `.rpk` files to `app/build/generated/bandapps/bandapps/` as `omb-nav.rpk` and `omb-qr.rpk` first, as CI does. `FacePreviewTest` can also check sample watch faces from a local folder set in `OMB_SAMPLE_FACES`; they are never committed.

## Support

OpenMemeBand is free and open source. If you find it useful and want to support ongoing development or help fund test hardware for additional bands, you can [sponsor on GitHub](https://github.com/sponsors/SparshKaushik).

## Licence

[MIT](LICENSE). Fonts are under the SIL Open Font License ([licence](docs/licenses/fonts-OFL.txt)), the app's icons are Material Symbols by Google under the Apache License 2.0 ([licence](docs/licenses/material-symbols-Apache-2.0.txt)), and world clock city data comes partly from [GeoNames](https://www.geonames.org/) under CC BY 4.0 ([notice](docs/licenses/geonames-CC-BY-4.0.txt)). Xiaomi, Mi and Smart Band are trademarks of their owners and are used here only to say which devices the app works with.

The names of AI apps and coding agents in the app (such as ChatGPT, Claude, Gemini, Grok, Codex and T3 Code) are trademarks of their owners. They're used only to say which apps the app can hand a prompt to, and OpenMemeBand isn't affiliated with or endorsed by them. No logos ship in this repository or the app: an installed app's icon comes from the phone, and the community store may serve the others. Neither is covered by the MIT licence.
