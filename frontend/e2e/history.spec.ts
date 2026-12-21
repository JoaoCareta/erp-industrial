import { test, expect } from "@playwright/test";
test("histórico após reiniciar a API", { tag: "@sozinho" }, async ({ page }) => {
  await page.goto("/");
  await page.locator("#username").fill("admin");
  await page.locator("#password").fill("demo-industrial");
  await page.locator("#kc-login").click();
  await page.getByRole("button", { name: "Engenharia" }).click();
  await page.getByRole("combobox", { name: "Produto pai" }).selectOption({ label: "Kit" });
  // O Kit do engineering.spec leva as peças pela ficha delas: a V2 congela a Roda republicada; a Base segue na V1 da ficha.
  for (const [version, line] of [
    [1, "Roda · 2 por unidade · corte → pintura · ficha da peça V1"],
    [2, "Roda · 4 por unidade · corte → lixamento → pintura · ficha da peça V2"],
  ] as const) {
    await page.getByRole("button", { name: "Consultar V" + version }).click();
    const heading = page.getByRole("heading", { name: "Kit · V" + version, exact: true });
    const sheet = page.getByRole("article").filter({ has: heading });
    await expect(sheet.getByText(line, { exact: true })).toBeVisible();
    await expect(sheet.getByText("Base · 1 por unidade · montagem · ficha da peça V1", { exact: true })).toBeVisible();
  }
  // A V2, consultada por último, trouxe o roteiro do produto; a V1 não tem.
  const productRoute = page.getByText("Roteiro do produto · Embalagem", { exact: true });
  await expect(productRoute).toBeVisible();
  await page.getByRole("button", { name: "Consultar V1" }).click();
  await expect(productRoute).toHaveCount(0);
});
