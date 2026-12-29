import { defineConfig } from "@playwright/test";

/**
 * As telas do staging publicado (docs/deploy.md, "Staging"). O endereço é fixo: este teste nunca abre a produção. Sem trace
 * nem print, que guardariam a senha digitada e os dados do cliente. A CI não roda esta pasta.
 */
export default defineConfig({
  testDir: ".",
  outputDir: "../test-results/staging",
  workers: 1,
  reporter: "list",
  use: {
    baseURL: "https://staging.mundoeduk.lufan.com.br",
    locale: "pt-BR",
    viewport: { width: 1366, height: 850 },
    trace: "off",
    screenshot: "off",
  },
});
