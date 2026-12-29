# Agents

Making or changing a Band 10 watch face (or one for the other targets)? Follow [`skill/SKILL.md`](skill/SKILL.md). It covers the brief → build → `sheet.png` → approval → hand-over → optional publish flow, the `data-omb` reference, targets and the band limits.

Working on Facekit itself:

- TypeScript ESM. Development uses Bun: `bun install` (the lockfile is `bun.lock`), and the source runs directly with `bun src/cli.ts …`. `bun run build` compiles `dist/` for the npm bin, which must keep working on Node 22.18+.
- `bun run test` runs vitest. The build tests need Chromium (`FACEKIT_CHROMIUM=/path/to/chromium` or `facekit install-browser`) and take a few minutes.
- `bun run typecheck` must pass. Code must be erasable TypeScript only: no enums, no parameter properties, no namespaces.
- The face file format is described in `../docs/protocol/spec-face-rpk-formats.md`. `src/format/` packs and parses it; `src/render/decode.ts` turns a built file back into drawable elements for previews. `test/face-bytes.test.ts` pins the packed bytes of a set of faces.
- `report.json` and the `facekit build` outputs are a contract with the store builder (`../docs/community-store.md` §2). Don't change them without updating that doc.
- After changing `faceJsonSchema` in `src/project.ts`, run `bun scripts/schema.ts` to regenerate `schema/face.schema.json`.
- Targets (screen sizes and their face formats) live in `targets.json`, loaded and checked by `src/targets.ts`. `band-212x520` is the only target tested on a device, and its output must stay byte-identical when you change the others: build the examples with a fixed `--id` before and after and compare `band-212x520/face.face`. `src/compile/fit.ts` scales a 212×520 layout to another target; `packMultiStyle` with `records: 'device'` writes the other targets' header and record layout.
