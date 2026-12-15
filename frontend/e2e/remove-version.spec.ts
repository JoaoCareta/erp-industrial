import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { addCatalogItem, loginToFactory, publishSheet, stepSectors } from "./catalog";

/**
 * ADR 0020: a V2 saiu errada e já tem OS. O administrador exclui a V2 na Engenharia: a ficha volta à V1, a Nova OS só oferece a
 * V1, e a OS criada com a V2 continua abrindo com as peças dela.
 */
test("a versão errada sai da Engenharia e da Nova OS, e a OS criada com ela continua", async ({ page }) => {
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const suffix = randomUUID().slice(0, 8);
  const name = "Vila errada " + suffix;
  const step = "Corte " + suffix;
  const productId = await addCatalogItem(page.request, authorization, "product", { code: "VE-" + suffix, name });
  const partId = await addCatalogItem(page.request, authorization, "part", { code: "TEL-" + suffix, name: "Telhado" });
  await stepSectors(page.request, authorization, [step]);
  const sheet = (quantity: number) => ({ pieces: [{ partId, quantity, steps: [step] }], materials: [] });
  await publishSheet(page.request, authorization, "/products/" + productId, sheet(1));
  await publishSheet(page.request, authorization, "/products/" + productId, sheet(10));
  const order = "/api/units/eduk/production-orders/" + randomUUID();
  await expect(await page.request.put(order, { headers, data: { productId, version: 2, quantity: 3 } })).toBeOK();

  const button = (label: string) => page.getByRole("button", { name: label, exact: true });
  await button("Engenharia").click();
  await page.getByRole("combobox", { name: "Produto pai", exact: true }).selectOption(productId);
  await expect(button("Consultar V2")).toHaveAttribute("aria-pressed", "true");
  await button("Excluir V2").click();
  const dialog = page.getByRole("dialog", { name: "Excluir a V2 de " + name + "?" });
  await expect(dialog).toContainText("As OS já criadas com a V2 continuam abrindo normalmente.");
  await dialog.getByRole("button", { name: "Excluir versão", exact: true }).click();
  await expect(page.getByText("V2 excluída.", { exact: true })).toBeVisible();
  await expect(button("Consultar V2")).toHaveCount(0);
  await expect(button("Consultar V1")).toHaveAttribute("aria-pressed", "true");

  await button("Ordens de produção").click();
  await button("Nova OS").click();
  await page.getByRole("combobox", { name: "Produto", exact: true }).selectOption(productId);
  const versions = page.getByRole("combobox", { name: "Versão da ficha", exact: true }).getByRole("option");
  await expect(versions.filter({ hasText: "1" })).toHaveCount(1);
  await expect(versions.filter({ hasText: "2" })).toHaveCount(0);
  const kept = await (await page.request.get(order, { headers })).json();
  expect([kept.version, kept.pieces[0].perKit]).toEqual([2, 10]);
});
