import { availableParallelism } from 'node:os'
import { defineConfig } from 'vitest/config'

export default defineConfig({
  test: {
    include: ['test/**/*.test.ts'],
    testTimeout: 60_000,
    hookTimeout: 900_000,
    // Test files run side by side; each one that builds faces starts its own Chromium.
    // That overloads a small machine, so test files take turns there. CI runners have nothing else to do.
    maxWorkers: !process.env.CI && availableParallelism() <= 2 ? 1 : undefined,
  },
})
