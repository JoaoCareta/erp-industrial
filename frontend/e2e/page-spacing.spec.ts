import { expect, test, type Locator } from "@playwright/test";
import { loginToFactory } from "./catalog";

test.use({ contextOptions: { reducedMotion: "reduce" } });

async function verticalGap(above: Locator, below: Locator) {
  await expect(above).toBeVisible();
  await expect(below).toBeVisible();
  const first = (await above.boundingBox())!;
  const next = (await below.boundingBox())!;
  return Math.round(next.y - (first.y + first.height));
}

test("separa os formulários dos históricos de compras e vendas", async ({ page }) => {
  await loginToFactory(page);
  for (const [area, action, history, filter] of [
    ["Compras", "Registrar compra", "Histórico de compras", "Material do resumo"],
    ["Vendas", "Registrar venda", "Histórico de vendas", "Filtrar por produto, canal ou data"],
  ]) {
    await page.getByRole("button", { name: area, exact: true }).click();
    const submit = page.getByRole("button", { name: action, exact: true });
    const heading = page.getByRole("heading", { name: history });
    const filterLabel = page.locator("label").filter({ hasText: filter });
    for (const width of [1440, 360]) {
      await page.setViewportSize({ width, height: 800 });
      if (area === "Vendas") {
        const inventory = page.getByText("Inventário inicial de acabados", { exact: true });
        expect(await verticalGap(submit, inventory)).toBeGreaterThanOrEqual(24);
        expect(await verticalGap(inventory, heading)).toBeGreaterThanOrEqual(24);
      } else {
        expect(await verticalGap(submit, heading)).toBeGreaterThanOrEqual(24);
      }
      expect(await verticalGap(heading, filterLabel)).toBeGreaterThanOrEqual(12);
    }
  }
});
