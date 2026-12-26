# Agents

[CONTRIBUTING.md](CONTRIBUTING.md) covers setup, code layout, and what a pull request needs. For watch faces and Facekit, follow [facekit/AGENTS.md](facekit/AGENTS.md).

## Building and testing

- On a small or shared machine (fewer than 4 cores or 16 GB of RAM), don't run `assemble`, `lint` or the full test tasks. Several of these at once, one per worktree, take over an hour instead of a few minutes and can bring the machine down. Push your branch, open a pull request and let CI run them.
- To check one thing locally, run one test class: `./gradlew :protocol:test --tests '*SleepScoreTest*'`.
- Run one Gradle build at a time, across all worktrees. Wait for a running build to finish instead of starting another.
- For an APK to try on a phone, run the **Dev build** workflow (`.github/workflows/dev.yml`), not `assembleDebug`.
- Pass these rules to any agent you start.
