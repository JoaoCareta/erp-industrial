import { defineConfig } from "vitest/config";
export default defineConfig({
  test: {
    reporters: ["default", "junit"],
    outputFile: { junit: "../reports/ui.xml" },
    environment: "jsdom",
    include: ["tests/**/*.test.{ts,tsx}"],
    setupFiles: ["tests/support/setup.ts"],
    coverage: {
      provider: "v8",
      include: ["{src,packages/*/src}/**/*.{ts,tsx}"],
      reporter: ["lcov", "text", "json-summary"],
    },
  },
});
