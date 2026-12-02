import { expect, test } from "@playwright/test";
import { loginToFactory } from "./catalog";

test("alinha Calcular preço aos campos e permite a quebra de linha no celular", async ({ page }) => {
  await page.route("**/costs/products", (route) =>
    route.fulfill({
      json: [{ productId: "kit", name: "Kit", version: 1 }],
    }),
  );
  await page.route("**/costs/products/kit/versions/1/stages", (route) => route.fulfill({ json: ["Etiquetagem"] }));
  await loginToFactory(page);
  await page.getByRole("button", { name: "Custos e preços" }).click();
  await page.getByLabel("Produto e versão").selectOption("kit|1");
  const submit = page.getByRole("button", { name: "Calcular preço" });
  const margin = page.getByLabel("Margem (%)");
  for (const width of [1440, 360]) {
    await page.setViewportSize({ width, height: 800 });
    await submit.scrollIntoViewIfNeeded();
    const field = (await margin.boundingBox())!;
    const button = (await submit.boundingBox())!;
    const aligned = Math.abs(button.y + button.height - field.y - field.height) <= 1;
    expect(width === 1440 ? aligned : aligned || button.y >= field.y + field.height).toBe(true);
    expect(button.x).toBeGreaterThanOrEqual(0);
    expect(button.x + button.width).toBeLessThanOrEqual(width);
  }
});
