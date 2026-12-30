import AxeBuilder from "@axe-core/playwright";
import { test, expect } from "@playwright/test";
import { menu } from "../packages/app/src/menu";
import { loginToFactory } from "./catalog";

/** Os dois níveis do axe que reprovam; `minor` e `moderate` ficam com a revisão. */
const BLOCKING = ["serious", "critical"];

test("nenhuma tela do menu tem violação de acessibilidade séria ou crítica", async ({ page }) => {
  test.setTimeout(300_000);
  // A entrada de cada tela anima a opacidade: medido no meio, o contraste sairia menor do que o da tela parada.
  await page.emulateMedia({ reducedMotion: "reduce" });
  await loginToFactory(page);
  const nav = page.getByRole("navigation", { name: "Menu principal" });
  const main = page.getByRole("main");
  const found: string[] = [];
  // Todas as telas são lidas antes da conferência: a falha lista tudo de uma vez.
  for (const { label } of menu) {
    const item = nav.getByRole("button", { name: label, exact: true });
    await item.click();
    await expect(item).toHaveAttribute("aria-current", "page");
    await expect(main).not.toContainText(/Consultando|Carregando|Calculando|Abrindo a tela/, {
      useInnerText: true,
      timeout: 20_000,
    });
    const { violations } = await new AxeBuilder({ page }).analyze();
    for (const { id, impact, nodes } of violations) {
      if (BLOCKING.includes(impact ?? "")) {
        found.push(...nodes.map((node) => `${label} · ${id} (${impact}) · ${node.target.join(" ")}`));
      }
    }
  }
  expect(found).toEqual([]);
});
