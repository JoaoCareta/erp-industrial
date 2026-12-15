import { defineConfig } from "vitest/config";
export default defineConfig({
  test: {
    reporters: ["default", "junit"],
    outputFile: { junit: "../reports/ui.xml" },
    environment: "jsdom",
    include: ["tests/**/*.test.{ts,tsx}"],
    setupFiles: ["tests/support/setup.ts"],
    // O limite só serve para soltar um teste preso: com a máquina carregada, os mais longos passam dos 5 s do padrão.
    testTimeout: 30_000,
    coverage: {
      provider: "v8",
      include: ["packages/*/src/**/*.{ts,tsx}"],
      reporter: ["lcov", "text", "json-summary"],
    },
  },
});
