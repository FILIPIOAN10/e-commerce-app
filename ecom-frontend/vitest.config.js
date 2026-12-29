import { defineConfig } from 'vitest/config'
import react from '@vitejs/plugin-react'

export default defineConfig({
  plugins: [react()],
  test: {
    environment: 'jsdom',
    globals: true,
    setupFiles: ['./src/test/setup.js'],
    css: false,
    // The data grids take seconds to draw in jsdom when every file runs at once,
    // and a busy machine went over the default five. No test is about speed.
    testTimeout: 20000,
    coverage: {
      // Every file, tested or not: counting only those a test loads hid the
      // pages nobody had written a test for.
      include: ['src/**/*.{js,jsx}'],
      exclude: ['src/test/**'],
      reporter: ['text-summary', 'html'],
      // A floor just under today's numbers (50 / 43 / 41 / 50). Raise it with them.
      thresholds: { lines: 49, branches: 41, functions: 40, statements: 48 },
    },
  },
})
