import { defineConfig } from 'vitest/config'

export default defineConfig({
  test: {
    include: ['test/**/*.test.ts'],
    testTimeout: 30_000,
    hookTimeout: 900_000,
    // Builds share one Chromium; keep files sequential so they don't fight over it.
    fileParallelism: false,
  },
})
