import { defineConfig } from '@playwright/test';

/**
 * Tests the running product in a browser. Start the server first, then run "npm run e2e". CHROMIUM names a browser
 * program; without it the installed Chrome is used.
 */
export default defineConfig({
  testDir: 'e2e',
  timeout: 120_000,
  expect: { timeout: 10_000 },
  workers: 1,
  reporter: 'list',
  use: {
    baseURL: process.env['ATLAS_URL'] ?? 'http://localhost:8787',
    viewport: { width: 1536, height: 864 },
    ...(process.env['CHROMIUM'] ? { launchOptions: { executablePath: process.env['CHROMIUM'] } } : { channel: 'chrome' }),
  },
});
