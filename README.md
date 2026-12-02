# OpenMemeBand

An open-source Android companion app for the **Xiaomi Smart Band 10**.

> Status: alpha. Built and tested against one Band 10; expect rough edges.

## Goals

- Talk to the band directly over Bluetooth, with no Xiaomi app or account needed once the band is paired.
- Keep health data on the device, with export to Health Connect and GPX/TCX.
- Native Kotlin, Jetpack Compose, Material 3 Expressive.

## Docs


## Building

```
./gradlew :app:assembleDebug
```

See [CONTRIBUTING.md](CONTRIBUTING.md#development-setup) for tests and lint. The band apps under `bandapp/` are built with Node (`npm ci && npx aiot build` in each folder). To bundle Navigate and QR codes into the APK, copy their `.rpk` files to `app/build/generated/bandapps/bandapps/` as `omb-nav.rpk` and `omb-qr.rpk` first, as CI does. `FacePreviewTest` can also check sample watch faces from a local folder set in `OMB_SAMPLE_FACES`; they are never committed.

## Licence

[MIT](LICENSE)
