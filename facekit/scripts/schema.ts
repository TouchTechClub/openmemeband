// Regenerates schema/face.schema.json from the zod schema in src/project.ts: `node scripts/schema.ts`.
import { writeFile } from 'node:fs/promises'
import { faceJsonSchemaDocument } from '../src/project.ts'

await writeFile(new URL('../schema/face.schema.json', import.meta.url), `${JSON.stringify(faceJsonSchemaDocument(), null, 2)}\n`)
