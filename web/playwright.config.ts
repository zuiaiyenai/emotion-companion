import { defineConfig } from '@playwright/test'

export default defineConfig({
  testDir: './e2e', workers: 1, timeout: 60000,
  use: { baseURL: process.env.WEB_URL || 'http://127.0.0.1:5173', viewport: { width: 1280, height: 800 },
    launchOptions: { executablePath: process.env.BROWSER_PATH || undefined } },
  outputDir: '../.artifacts/browser',
})
