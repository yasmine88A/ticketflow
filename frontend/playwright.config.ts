import { defineConfig } from '@playwright/test';
export default defineConfig({
  testDir: './e2e',
  timeout: 90000,
  expect: { timeout: 20000 },
  fullyParallel: false,
  workers: 1,
  reporter: [['list'], ['html', { open: 'never' }]],
  use: {
    baseURL: 'http://localhost:4200',
    browserName: 'chromium',
    channel: process.env.TICKETFLOW_E2E_BROWSER_PATH ? undefined : 'msedge',
    launchOptions: { executablePath: process.env.TICKETFLOW_E2E_BROWSER_PATH },
    viewport: { width: 1440, height: 1000 },
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure'
  }
});
