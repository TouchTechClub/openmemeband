# Privacy policy

Last updated: 22 December 2026

OpenMemeBand is an open-source Android app for the Xiaomi Smart Band 10. This policy covers the app. It is short because the app collects very little: no accounts, no ads, and no analytics or tracking today. Everything below can be checked in the source code in this repository.

## In short

- Your health data, notifications, contacts and settings stay on your phone and your band.
- Only two things go online today: weather from Open-Meteo, and the update check on GitHub. Two more only if you turn them on: Strava, for your workouts, and the community face store.
- A later version will be able to send anonymous crash reports, error logs and usage statistics to help fix bugs. It will ask you first, and nothing is sent unless you say yes.
- We don't sell or share data, and we don't show ads.

## What stays on your phone

The app keeps these in its private storage on your phone. They aren't uploaded anywhere, apart from workouts if you connect Strava (see below).

- **Band and health data**: activity, heart rate, blood oxygen, stress, sleep, workouts and their GPS routes, and the readiness and training figures the app works out from them.
- **Your band's auth key**, sealed by the phone's Keystore. It is never logged, backed up or shared.
- **Your Strava sign-in**, if you connect it: your API app's client secret and the access tokens, sealed the same way and never logged or backed up.
- **Settings and lists**: alarms, tasks, world clocks, QR codes, cycle tracking, alert rules, watch faces and their previews.
- **The app's log**: what the app did and any crash, kept so you can share it when reporting a problem. It never contains message contents, your auth key or your location.

Android's own cloud backup is turned off for the app. The app's backup feature writes one file to a place you choose, and it never includes the auth key or the log.

## What the app uses, and why

- **Notifications, calls and messages**: forwarded to your band, and to nothing else.
- **Contacts**: only the contacts you star as favourites are sent to the band. Call history stays on the phone.
- **Calendar**: upcoming events are shown on the band.
- **Location**: for weather (see below), and for GPS routes during a workout you start from the band. Location is never logged.
- **Bluetooth and nearby devices**: to talk to the band.
- **Health Connect**, only if you turn it on: the app writes your band's data there, so other apps you choose can read it. It never reads other apps' health data.
- **Mi Fitness import**, only if you use it: the export and its password are read on the phone and used for that import only.

## What goes online

- **Weather**, from [Open-Meteo](https://open-meteo.com/en/terms#privacy): the app sends the coordinates of your weather place, rounded to about 1 km, and the text you type when searching for a city. Air quality comes from the same service.
- **Update check**, from GitHub: once a day while the app is open, it downloads the latest release's details and, when you update, the APK. GitHub sees your IP address, as with any download ([GitHub's privacy statement](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement)). You can turn the check off in Settings → Updates.
- **Strava**, only if you connect it: workouts that end after you connect are uploaded to your Strava account after each sync (you can turn that off), and any workout you send from its page. Each upload holds the workout's sport, times, distance, calories, heart rate, pace, cadence and, for outdoor workouts, the GPS route. The app signs in with a Strava API app you create yourself, sends straight to Strava, and reads back only your name and whether the upload worked. Disconnecting asks Strava to end the app's access; workouts already on Strava stay there until you delete them. [Strava's privacy policy](https://www.strava.com/legal/privacy) applies to what it receives.
- **Community face store**, only if you turn it on (off by default): the app shows the store website at store.omb.touchtech.club. It sends:
  - a random ID the app made just for the store, so the store can count one install and one like per phone. It isn't linked to you, your phone or your band, and the store keeps only a keyed hash of it;
  - the IDs of the watch faces on your band, to show which store faces you have and which have updates. The store doesn't keep them.
  - the face build your band takes, which names its screen size (for example band-212x520), so the store lists faces made for it. The store doesn't keep it.

  The store sees your IP address for rate limiting and doesn't store it. No account, name or health data is sent. Details: [docs/community-store.md §6](docs/community-store.md#6-privacy). While the store is on, the "Design your own face" sheet also loads the logos of AI apps that aren't installed on your phone from the store.
- **Design your own face**: tapping an AI app copies a prompt and opens that app with it. Nothing goes to us; the app you choose handles it under its own policy.
- **Links you open**: the app opens links in your browser or in other apps, and those services' own policies apply.

## Diagnostics (planned)

A future version will offer to send diagnostics, so we can find crashes and bugs we can't reproduce.

- **Off until you agree.** The app will ask you once. If you don't answer yes, nothing is sent. You can change your answer at any time in Settings.
- **What it would send**: crash reports (where in the app's code it failed), error logs, and counts of which features are used. With these, it would send the app version, Android version, phone model, and band model and firmware. A random ID would group reports from one install; it isn't linked to you, your phone or your band, and turning diagnostics off deletes it.
- **What it would never send**: health data, message or notification contents, contacts, calendar events, location, names, your band's auth key or its MAC address.
- **Where it goes and for how long**: not decided yet. This policy will be updated to name the service, where it stores the data and how long it keeps it, before the version that adds diagnostics is released.

## Your choices

- Every online feature above can be turned off or left unused, and the app still works with your band.
- To delete everything the app holds, clear its data in Android's settings or uninstall it. Nothing about you is kept anywhere else.

## Changes

Changes to this policy are made in this file, so its history shows every change. When a new version of the app sends something it didn't before, the app will say so, and ask first where this policy says it will.

## Contact

Questions or concerns: open an issue at [github.com/TouchTechClub/openmemeband](https://github.com/TouchTechClub/openmemeband/issues). For anything private, use the repository's [private security report](https://github.com/TouchTechClub/openmemeband/security/advisories/new).
