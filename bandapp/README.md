# Band apps

Quick apps (`.rpk`) for the Xiaomi Smart Band 10, written for Xiaomi's Vela JS framework and built with Xiaomi's open `aiot-toolkit` (ISC).

| Folder | App | What it's for |
|---|---|---|
| `probe/` | OMB Probe (`club.touchtech.openmemeband.probe`) | Reports which system modules the band gives apps, and tests messages with the phone, keep-screen-on and screen-off behaviour |

## Building

CI builds every app on each push and attaches the `.rpk` to the pre-release next to the APK. On `main` it signs with our release key (repo secrets `RPK_SIGN_PRIVATE_PEM` and `RPK_SIGN_CERT_PEM`); elsewhere it uses the toolkit's debug key. Keep using the same key: the band may refuse to update an app whose certificate changed.

To check a change compiles: `npm ci --ignore-scripts && npx aiot build` inside the app's folder.

## Talking to the phone

Apps talk to OpenMemeBand through `@system.interconnect`. On the wire that's type 20: 20/4 opens the app, 20/8 carries phone → band messages, 20/9 band → phone, and 20/7 ends the session (docs/protocol/spec-watchfaces-apps.md §2). Payloads are UTF-8 JSON with a `t` field naming the message.
