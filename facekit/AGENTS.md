# Agents

Making or changing a Band 10 watch face? Follow [`skill/SKILL.md`](skill/SKILL.md). It covers the brief → build → `sheet.png` → approval → hand-over → optional publish flow, the `data-omb` reference and the band limits.

Working on Facekit itself:

- TypeScript ESM. Development uses Bun: `bun install` (the lockfile is `bun.lock`), and the source runs directly with `bun src/cli.ts …`. `bun run build` compiles `dist/` for the npm bin, which must keep working on Node 22.18+.
- `bun run test` runs vitest. The build tests need Chromium (`FACEKIT_CHROMIUM=/path/to/chromium` or `facekit install-browser`) and take a few minutes.
- `bun run typecheck` must pass. Code must be erasable TypeScript only: no enums, no parameter properties, no namespaces.
- The face file format is described in `../docs/protocol/spec-face-rpk-formats.md`. `src/format/` packs and parses it; `src/render/decode.ts` turns a built file back into drawable elements for previews.
- `report.json` and the `facekit build` outputs are a contract with the store builder (`../docs/community-store.md` §2). Don't change them without updating that doc.
- After changing `faceJsonSchema` in `src/project.ts`, run `bun scripts/schema.ts` to regenerate `schema/face.schema.json`.
