import { expect as patient, test } from "@playwright/test";
import { checkNotNull } from "../tests/support/checkNotNull";

/** A resposta atravessa a internet e o Cloudflare. */
const expect = patient.configure({ timeout: 20_000 });
test.setTimeout(120_000);

/** Só abre as telas, sem gravar nada: os dados são a cópia dos do cliente. */
test("cada tela do menu abre no staging sem erro", async ({ page }) => {
  const password = checkNotNull(process.env.ERP_STAGING_PASSWORD, "ERP_STAGING_PASSWORD (docs/deploy.md, Staging)");
  const failures: string[] = [];
  page.on("response", (res) => {
    if (res.status() >= 400) failures.push(res.status() + " " + new URL(res.url()).pathname);
  });
  page.on("pageerror", (error) => failures.push(error.message));
  page.on("console", (message) => {
    if (message.type() === "error") failures.push(message.text());
  });

  await page.goto("/");
  await page.locator("#username").fill("teste.staging");
  await page.locator("#password").fill(password.trim());
  await page.locator("#kc-login").click();

  const menu = page.getByRole("navigation", { name: "Menu principal" }).getByRole("button");
  await expect(menu.first()).toBeVisible();
  const screens = await menu.allInnerTexts();
  expect(screens.length).toBeGreaterThan(1);
  for (const [index, screen] of screens.entries()) {
    await test.step(screen, async () => {
      await menu.nth(index).click();
      await expect(menu.nth(index)).toHaveAttribute("aria-current", "page");
      const main = page.getByRole("main");
      await expect(main.getByRole("heading", { level: 1 })).toBeVisible();
      await expect(main).not.toContainText(/Carregando|Abrindo a tela/);
      await expect(main.getByRole("alert").filter({ hasText: /\S/ })).toHaveCount(0);
      expect(failures, screen).toEqual([]);
    });
  }
});
