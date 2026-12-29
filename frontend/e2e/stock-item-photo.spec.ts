import { randomUUID } from "node:crypto";
import { test, expect } from "@playwright/test";
import { addCatalogItem, loginToFactory, openBalance } from "./catalog";

test("a foto da placa cadastrada em Engenharia acompanha o produto intermediário no Estoque", async ({ page }) => {
  const authorization = await loginToFactory(page);
  const code = "UF-" + randomUUID().slice(0, 8);
  const name = "Placa 2,5 mm branca UF";
  const category = await addCatalogItem(page.request, authorization, "category", { code, name: code });
  const unit = await addCatalogItem(page.request, authorization, "unit", {
    code,
    name: "Placa " + code,
    dimension: "contagem",
  });
  const button = (label: string) => page.getByRole("button", { name: label, exact: true });
  const editor = async () => {
    await button("Engenharia").click();
    await button("Cadastros").click();
    await page.getByRole("combobox", { name: "Tipo", exact: true }).selectOption("intermediateProduct");
  };
  const photo = await page.evaluate(() => {
    const canvas = document.createElement("canvas");
    canvas.width = 3;
    canvas.height = 2;
    const context = canvas.getContext("2d");
    if (context === null) throw new Error("canvas sem contexto 2d");
    context.fillStyle = "white";
    context.fillRect(0, 0, 3, 2);
    return canvas.toDataURL("image/png");
  });
  await editor();
  await page.getByLabel("Código", { exact: true }).fill(code);
  await page.getByLabel("Descrição", { exact: true }).fill(name);
  await page.getByRole("combobox", { name: "Família do material", exact: true }).selectOption(category);
  await page.getByRole("combobox", { name: "Unidade de referência", exact: true }).selectOption(unit);
  await page.getByLabel("Foto do item").setInputFiles({
    name: "placa-branca.png",
    mimeType: "image/png",
    buffer: Buffer.from(photo.split(",")[1], "base64"),
  });
  await expect(page.getByRole("img", { name: "Foto do item" })).toHaveAttribute("src", photo);
  const created = page.waitForResponse(
    (response) => response.url().endsWith("/catalog/material") && response.request().method() === "POST",
  );
  await button("Salvar cadastro").click();
  const response = await created;
  expect(response.ok()).toBe(true);
  const { id } = await response.json();
  await expect(button(code + " · " + name)).toBeVisible();

  const viewStock = async () => {
    await button("Estoque").click();
    await page.getByRole("tab", { name: "Produtos intermediários" }).click();
    const loaded = page.waitForResponse((response) => response.url().endsWith("/stock/items/" + id + "/photo"));
    await openBalance(page, id);
    const result = await loaded;
    expect(result.ok()).toBe(true);
    return result.json();
  };
  // O servidor grava a imagem codificada de novo: o formato e o tamanho se mantêm, os bytes não.
  const { dataUrl: stored } = await viewStock();
  expect(stored).toMatch(/^data:image\/png;base64,/);
  const displayed = page.getByRole("img", { name: "Foto de " + name });
  await expect(displayed).toHaveAttribute("src", stored);
  await expect.poll(() => displayed.evaluate((el) => (el as HTMLImageElement).naturalWidth)).toBe(3);
  await editor();
  await button(code + " · " + name).click();
  await button("Remover foto").click();
  await page
    .getByRole("dialog", { name: "Remover foto?" })
    .getByRole("button", { name: "Remover", exact: true })
    .click();
  const updated = page.waitForResponse(
    (response) => response.url().endsWith("/catalog/material/" + id) && response.request().method() === "PUT",
  );
  await button("Salvar alterações").click();
  expect((await updated).ok()).toBe(true);
  expect(await viewStock()).toEqual({ dataUrl: null });
  await expect(displayed).toHaveCount(0);
  // Sem foto, o cartão do saldo não guarda lugar para ela.
  await expect(page.locator(".stock-photo")).toHaveCount(0);
});
