import { randomUUID } from "node:crypto";
import { expect, test, type Locator } from "@playwright/test";
import { addCatalogItem, loginToFactory } from "./catalog";
import { checkNotNull } from "../tests/support/checkNotNull";

test.use({ contextOptions: { reducedMotion: "reduce" } });

async function verticalGap(above: Locator, below: Locator) {
  await expect(above).toBeVisible();
  await expect(below).toBeVisible();
  const first = checkNotNull(await above.boundingBox(), "caixa de cima");
  const next = checkNotNull(await below.boundingBox(), "caixa de baixo");
  return Math.round(next.y - (first.y + first.height));
}

test("separa os formulários dos históricos de compras e vendas", async ({ page }) => {
  const authorization = await loginToFactory(page);
  // O estoque de acabados só aparece com algum produto cadastrado.
  const suffix = randomUUID().slice(0, 8);
  await addCatalogItem(page.request, authorization, "product", { code: "ESP-" + suffix, name: "Produto " + suffix });
  for (const [area, action, history, filter] of [
    ["Compras", "Registrar compra", "Histórico de compras", "Material"],
    ["Vendas", "Registrar venda", "Histórico de vendas", "Filtrar por produto, canal ou data"],
  ]) {
    // Na tela estreita o menu fica recolhido: a troca de tela é na larga.
    await page.setViewportSize({ width: 1440, height: 800 });
    await page.getByRole("button", { name: area, exact: true }).click();
    const submit = page.getByRole("button", { name: action, exact: true });
    const heading = page.getByRole("heading", { name: history });
    const filterLabel = page.locator("label").filter({ hasText: filter });
    for (const width of [1440, 360]) {
      await page.setViewportSize({ width, height: 800 });
      if (area === "Vendas") {
        const stock = page.getByRole("heading", { name: "Estoque de acabados" });
        expect(await verticalGap(submit, stock)).toBeGreaterThanOrEqual(24);
        expect(await verticalGap(page.getByText("Ver movimento", { exact: true }), heading)).toBeGreaterThanOrEqual(24);
      } else {
        expect(await verticalGap(submit, heading)).toBeGreaterThanOrEqual(24);
      }
      expect(await verticalGap(heading, filterLabel)).toBeGreaterThanOrEqual(12);
    }
  }
});
