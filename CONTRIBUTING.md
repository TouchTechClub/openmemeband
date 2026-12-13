# Contributing to OpenMemeBand

Thanks for helping. OpenMemeBand is MIT-licensed, so you are also free to fork it and take it in your own direction. You don't need to ask.

This guide covers what a pull request needs before it can be merged. Most of it comes down to one thing: a reviewer has to be able to see the problem and see that it is fixed.

## Bug reports

Open an issue with the **Bug report** form. Fill in:

- Band model and firmware version (shown on the Band tab), phone model and Android version, and the OpenMemeBand version.
- **Steps to reproduce**, numbered, starting from a state anyone can reach ("App connected, Band tab open"). Say how often it happens: every time, sometimes, once.
- What you expected and what happened instead.
- Logs: Settings → Share logs. They hold message counts and codes only, but look through them before you post. Never post your band's auth key.

A report we can't reproduce usually can't be fixed, so the steps matter more than anything else.

## Fixes

A fix pull request needs:

1. **A linked issue**, or the same details in the PR: device, versions, steps to reproduce.
2. **How to reproduce the bug before your change**: exact steps, and what you saw.
3. **How you checked the fix**: the same steps after your change, on which band and firmware. A short screen recording or screenshots help a lot for anything visible.
4. **A test** when the bug is in `protocol/` (parsing, encoding, calculations). Write a unit test that fails without your fix.
5. One problem per pull request. Unrelated clean-ups go in their own PR.

## New device support

Support for another band or watch is welcome, but a device is only added when everything it claims to support is shown working. The PR needs:

- **The device**: exact model name and number, region, and firmware version.
- **A feature table**: every feature in the app with ✅ works, ❌ not supported by the device (hidden in the app), or ⚠️ partly works (with what's missing).
- **A demo of every ✅ feature on the real device**: a screen recording of the phone with the band in view, or a recording plus photos of the band. Pairing, connection, notifications, health sync and every settings page you mark as working must be in it.
- **Logs** from a full sync (Settings → Share logs).
- **Tests** for any new message formats in `protocol/`.
- Unsupported features must be hidden for that device, not shown and failing.

If you can't cover everything yet, open a draft PR with the table filled in so far. We can work through it together.

## Ground rules

- **Your own work only.** Contribute code you wrote, or code under an MIT-compatible licence with its notice kept. Don't include code, protocol definitions, binaries, images or other assets taken from other apps.
- **Privacy.** No real health data, contacts, messages, locations or auth keys in code, tests, logs, screenshots or issues. Use made-up values in tests.
- **No new network services.** The app talks to the band over Bluetooth and keeps data on the phone. Anything that sends data elsewhere needs discussion in an issue first.
- **Be kind.** Assume good intent and keep reviews about the code.

## Development setup

You need JDK 17 and the Android SDK (platform 37.1). Node 22 is only needed for the band apps.

```
./gradlew :protocol:test        # unit tests for the protocol module
./gradlew ktlintCheck           # Kotlin style (ktlintFormat fixes most of it)
./gradlew :app:lintDebug        # Android lint
./gradlew :app:assembleDebug    # debug APK
```

- `protocol/` is plain Kotlin with no Android code: wire formats, parsers and calculations. Put logic here when you can, so it can be unit tested.
- `app/` is the Android app (Jetpack Compose, Material 3).
- `bandapp/` holds the apps that run on the band. Build one with `npm ci --ignore-scripts && npx aiot build` in its folder.
- `docs/protocol/` describes the band's protocol. Update it when you change how a message is read or written.

Debug builds are a separate app (**OMB Dev**, package `club.touchtech.openmemeband.debug`) signed with your machine's debug key, so they install next to a stable or nightly OpenMemeBand without touching it. They have no update channel, so the in-app updater is off. CI builds pull requests the same way. Nightly, dev, and stable builds are release builds signed with the project's key, with `OMB_VERSION_CODE` set to +1 above the highest published release across all channels and the updater turned on by `OMB_UPDATE_CHANNEL`.

## Pull requests and CI

- Branch from `main` and keep the PR focused. Rebase on `main` if it falls behind.
- Write commit messages in plain English: a short summary line, then what changed and why.
- CI runs lint, tests and a debug build. On a PR from a fork it runs on GitHub's free runners without any secrets, and a maintainer approves each run before it starts. Changes under `.github/`, to the Gradle build or to the band apps' dependencies get a closer review, because that code runs in CI.
- Every PR is reviewed before it is merged. Small, well-described PRs get reviewed fastest.
