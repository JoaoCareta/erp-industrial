import { defineConfig } from "@playwright/test";
export default defineConfig({
  testDir: "e2e",
  workers: 1,
  // Um `test.only` esquecido deixaria os outros de fora; o Vitest já o recusa na CI (`allowOnly`).
  forbidOnly: !!process.env.CI,
  reporter: [["list"], ["junit"]],
  use: {
    baseURL: process.env.WEB_ORIGIN || "http://localhost:18081",
    trace: "retain-on-failure",
  },
});
