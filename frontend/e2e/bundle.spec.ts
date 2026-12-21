import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { addCatalogItem, countingUnit, finishRouting, loginToFactory, stepSectors, stepTime } from "./catalog";
import { plant } from "./village";

/**
 * Kit de produtos (ADR 0028): o Kit Ninja leva 1 Bandana e 2 Shurikens do estoque de acabados, 1 caixa e a Embalagem. A ficha
 * é montada na tela; a separação de 2 kits tira os produtos do disponível; conferidos, os 2 kits entram no estoque deles e os
 * produtos saem do físico.
 */
test("monta o kit com os produtos do estoque de acabados e o kit entra no estoque dele", async ({ page }) => {
  test.slow(); // Publica a ficha na tela, separa no Planejamento e confere antes de abrir o Estoque.
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const suffix = randomUUID().slice(0, 8);
  const put = async (path: string, data?: object) => {
    const response = await page.request.put(plant + path, { headers, data });
    expect(response.ok(), await response.text()).toBe(true);
    const body = await response.text();
    return body ? JSON.parse(body) : null;
  };
  const product = (code: string, name: string, isBundle = false) =>
    addCatalogItem(page.request, authorization, "product", {
      code: code + "-" + suffix,
      name: name + " " + suffix,
      isBundle,
    });
  const bandana = await product("BAN", "Bandana");
  const shuriken = await product("SHU", "Shuriken");
  const ninja = await product("KN", "Kit Ninja", true);
  const box = await countingUnit(page.request, authorization, "CX", "Caixa");
  const categoryId = await addCatalogItem(page.request, authorization, "category", {
    code: "EMB-" + suffix,
    name: "Embalagens " + suffix,
  });
  const carton = await addCatalogItem(page.request, authorization, "material", {
    code: "CX-" + suffix,
    name: "Caixa " + suffix,
    categoryId,
    unitId: box,
  });
  const step = "Embalagem " + suffix;
  await stepSectors(page.request, authorization, [step]);
  await put("/sales/products/" + bandana + "/opening/" + randomUUID(), { quantity: 5 });
  await put("/sales/products/" + shuriken + "/opening/" + randomUUID(), { quantity: 10 });
  await put("/stock/materials/" + carton + "/opening/" + randomUUID(), { unitId: box, quantity: "10" });

  const button = (name: string) => page.getByRole("button", { name, exact: true });
  const label = (name: string) => page.getByLabel(name, { exact: true });
  const select = (name: string) => page.getByRole("combobox", { name, exact: true });
  const choose = async (field: string, index: number, code: string, name: string) => {
    await label(field)
      .nth(index)
      .fill(code + "-" + suffix);
    await button(code + "-" + suffix + " · " + name + " " + suffix).click();
  };
  await button("Engenharia").click();
  await select("Ficha de").selectOption("bundle");
  await select("Kit").selectOption(ninja);
  await choose("Produto do kit", 0, "BAN", "Bandana");
  await button("Adicionar item").click();
  await choose("Produto do kit", 1, "SHU", "Shuriken");
  await label("Quantidade por unidade").nth(1).fill("2");
  await button("Adicionar item").click();
  await select("Tipo de item").nth(2).selectOption("material");
  await choose("Item direto", 0, "CX", "Caixa");
  await label("Nova etapa").fill(step);
  await button("Incluir etapa").click();
  await stepTime(page, step, "2");
  await button("Publicar ficha").click();
  const sheet = page.getByRole("article");
  await expect(sheet.getByRole("heading", { name: "Kit Ninja " + suffix + " · V1" })).toBeVisible();
  await expect(sheet.getByText("Shuriken " + suffix + " · 2 por unidade", { exact: true })).toBeVisible();
  await expect(sheet.getByText("Roteiro do kit · " + step, { exact: true })).toBeVisible();

  const orderId = randomUUID();
  const order = "/production-orders/" + orderId;
  await put(order, { productId: ninja, version: 1, quantity: 2 });
  await put(order + "/release");
  await button("Planejamento").click();
  await select("Ficha publicada").selectOption(ninja + "|1");
  const detail = page.getByRole("region", { name: "Detalhe de montagem" });
  await expect(detail.getByText("Físico 10 · 2 por unidade", { exact: true })).toBeVisible();
  await select("OS da montagem").selectOption(orderId);
  await label("Unidades para simular").fill("2");
  await button("Simular separação").click();
  await button("Confirmar separação").click();
  await expect(detail.getByText("Separação de 2 unidades · Conferidas 0 · 2 aguardando conferência")).toBeVisible();

  await finishRouting(page.request, authorization, plant + order);
  await put(order + "/finished-receipts/" + randomUUID(), { quantity: 2 });
  await button("Estoque").click();
  await page.getByRole("tab", { name: "Produtos", exact: true }).click();
  await select("Produto").selectOption(shuriken);
  await expect(page.getByText("Usados em kits: 4 unidades.", { exact: true })).toBeVisible();
  await select("Produto").selectOption(ninja);
  await expect(page.getByText("2 unidades").first()).toBeVisible();
});
