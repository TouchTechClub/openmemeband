# Contributing to OpenMemeBand

Thanks for helping. OpenMemeBand is MIT-licensed, so you are also free to fork it and take it in your own direction. You don't need to ask.

This guide covers what a pull request needs before it can be merged. Most of it comes down to one thing: a reviewer has to be able to see the problem and see that it is fixed.

## Bug reports

Open an issue with the **Bug report** form. Fill in:

- Band model and firmware version (shown in Settings → Band & connection), phone model and Android version, and the OpenMemeBand version.
- **Steps to reproduce**, numbered, starting from a state anyone can reach ("App connected, Band tab open"). Say how often it happens: every time, sometimes, once.
- What you expected and what happened instead.
- Logs: Settings → Diagnostics & developer → Share logs. They hold message counts and codes only, but look through them before you post. Never post your band's auth key.

A report we can't reproduce usually can't be fixed, so the steps matter more than anything else.

## Fixes

A fix pull request needs:

1. **A linked issue**, or the same details in the PR: device, versions, steps to reproduce.
2. **How to reproduce the bug before your change**: exact steps, and what you saw.
3. **How you checked the fix**: the same steps after your change, on which band and firmware. A short screen recording or screenshots help a lot for anything visible.
4. **A test** when the bug is in `protocol/` (parsing, encoding, calculations). Write a unit test that fails without your fix.
5. One problem per pull request. Unrelated clean-ups go in their own PR.

## New device support

OpenMemeBand sorts devices into three support tiers. Each known device has an entry in the device registry (`protocol/src/main/kotlin/club/touchtech/openmemeband/protocol/devices/DeviceRegistry.kt`), and [the README](README.md#supported-devices) lists them.

| Tier | What it means | What it takes |
|---|---|---|
| **Tested** | The people who build the app have seen every listed feature work on the device. | Everything under [Tested](#tested) below |
| **Community-tested** | Users say the core features work. Nobody on the team has checked. | A description of the device, shared logs and a filled feature table, see [Community-tested](#community-tested) |
| **Untested** | Listed in the registry but nobody has reported on it, or any other Xiaomi wearable. You can still set it up; the app warns that it's untested. | Nothing. An issue with shared logs helps move it up |

Some devices can't work with the app yet: they only connect over Bluetooth LE, they run Wear OS, or (the Xiaomi Watch 5) they pair without a Xiaomi account. Their registry entries say why (`unsupported`), and setup shows the reason instead of trying to connect. If you think the reason is wrong for your device, open an issue that describes it and attach [shared logs](#shared-logs).

Whatever the tier, a feature the device doesn't offer is hidden for that device, not shown and failing.

### Shared logs

Connect the band and let it sync, then share the app's logs: Settings → Diagnostics & developer → **Share logs**. Attach the file to the issue.

The logs have the app and phone versions, the band's model code and firmware, the capability words from login, which features the band offered or refused, which kinds of activity file the app can't read yet, and band messages it doesn't handle yet, with their text replaced by its length. They have no auth key and no notification contents, but they can have the band's Bluetooth name. Look through them before you post.

### Community-tested

Open an issue with the **New device support** form and fill in:

- **The device**: exact model name and number, region, and firmware version.
- **Shared logs**, from a connected band after a sync (see [Shared logs](#shared-logs)).
- **A feature table**: every feature in the form with ✅ works, ❌ not offered by the device, ⚠️ partly works (say what's missing), or ❔ not tried.

That's enough to add the device to the registry as community-tested, fill in what the logs confirm (model code, Bluetooth name) and hide what the device refuses.

### Tested

A device moves to tested when everything it claims to support is shown working. The PR needs:

- Everything listed for community-tested.
- **A demo of every ✅ feature on the real device**: a screen recording of the phone with the band in view, or a recording plus photos of the band. Pairing, connection, notifications, health sync and every settings page you mark as working must be in it.
- **Tests** for any new message formats in `protocol/`.
- Unsupported features hidden for that device, through its entry in the device registry.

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
- `docs/TRANSLATIONS.md` explains how to add or update app translations and run the string validator (`python3 tools/l10n/check_strings.py`).

Debug builds are a separate app (**OMB Dev**, package `club.touchtech.openmemeband.debug`) signed with your machine's debug key, so they install next to a stable or nightly OpenMemeBand without touching it. They have no update channel, so the in-app updater is off. CI builds pull requests the same way. Nightly, dev, and stable builds are release builds signed with the project's key, with the updater turned on by `OMB_UPDATE_CHANNEL`. `OMB_VERSION_CODE` is +2 above the highest published release for nightly and stable builds, and +1 for dev builds, so a dev build installs over the last release and the next release installs over it. Dev builds are workflow artifacts of the **Dev build** workflow (kept 30 days), not releases.

## Pull requests and CI

- Branch from `main` and keep the PR focused. Rebase on `main` if it falls behind.
- Write commit messages in plain English: a short summary line, then what changed and why.
- CI runs lint, tests and a debug build. On a PR from a fork it runs on GitHub's free runners without any secrets, and a maintainer approves each run before it starts. Changes under `.github/`, to the Gradle build or to the band apps' dependencies get a closer review, because that code runs in CI.
- Every PR is reviewed before it is merged. Small, well-described PRs get reviewed fastest.
