import { test, expect } from "@playwright/test";
test("histórico após reiniciar a API", { tag: "@sozinho" }, async ({ page }) => {
  await page.goto("/");
  await page.locator("#username").fill("admin");
  await page.locator("#password").fill("demo-industrial");
  await page.locator("#kc-login").click();
  await page.getByRole("button", { name: "Engenharia" }).click();
  await page.getByRole("combobox", { name: "Produto pai" }).selectOption({ label: "Kit" });
  for (const [version, line, base] of [
    [1, "Roda · 2 por kit · corte → pintura", "Base · 1 por kit · montagem"],
    [2, "Roda · 4 por kit · corte → lixamento → pintura", "Base · 1 por kit · montagem → Furação"],
  ] as const) {
    await page.getByRole("button", { name: "Consultar V" + version }).click();
    await expect(page.getByText(line, { exact: true })).toBeVisible();
    await expect(page.getByText(base, { exact: true })).toBeVisible();
  }
  // A V2, consultada por último, trouxe o roteiro do produto; a V1 não tem.
  const productRoute = page.getByText("Roteiro do produto · Embalagem", { exact: true });
  await expect(productRoute).toBeVisible();
  await page.getByRole("button", { name: "Consultar V1" }).click();
  await expect(productRoute).toHaveCount(0);
});
