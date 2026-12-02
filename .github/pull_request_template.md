## What and why

<!-- What this changes and why. Link the issue: Fixes #123 -->

## How to reproduce (before)

<!-- Device, firmware, Android version, and the exact steps that show the problem. -->

## How I checked it (after)

<!-- The same steps after the change, on which device and firmware. Recordings or screenshots for anything visible. -->

## Checklist

- [ ] `./gradlew :protocol:test ktlintCheck :app:lintDebug` passes
- [ ] Tests added for changes in `protocol/`
- [ ] `docs/protocol/` updated if a message format changed
- [ ] No auth keys, real health data, contacts, messages or locations anywhere in this PR
- [ ] All code is my own or under an MIT-compatible licence (see CONTRIBUTING.md)
