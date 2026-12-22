import { test, expect } from "@playwright/test";
import { openSheet, sheetLine } from "./catalog";

test("histórico após reiniciar a API", { tag: "@sozinho" }, async ({ page }) => {
  await page.goto("/");
  await page.locator("#username").fill("admin");
  await page.locator("#password").fill("demo-industrial");
  await page.locator("#kc-login").click();
  await page.getByRole("button", { name: "Engenharia" }).click();
  await openSheet(page, "Produto", "K1", "Kit");
  // O Kit do engineering.spec leva as peças pela ficha delas: a V2 congela a Roda republicada; a Base segue na V1 da ficha.
  for (const [version, line] of [
    [1, ["Roda", "2", "Corte → Pintura", "V1"]],
    [2, ["Roda", "4", "Corte → Lixamento → Pintura", "V2"]],
  ] as const) {
    await page.getByRole("button", { name: "Consultar V" + version }).click();
    await expect(page.getByRole("heading", { name: "Kit · V" + version, exact: true })).toBeVisible();
    await expect(sheetLine(page, "Roda")).toHaveText([...line]);
    await expect(sheetLine(page, "Base")).toHaveText(["Base", "1", "Montagem", "V1"]);
  }
  // A V2, consultada por último, trouxe o roteiro do produto; a V1 não tem.
  const productRoute = page.getByText("Roteiro do produto · Embalagem", { exact: true });
  await expect(productRoute).toBeVisible();
  await page.getByRole("button", { name: "Consultar V1" }).click();
  await expect(productRoute).toHaveCount(0);
});
