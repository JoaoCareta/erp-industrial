import { randomUUID } from "node:crypto";
import { expect, type Page, test } from "@playwright/test";
import {
  addCatalogItem,
  countingUnit,
  finishRouting,
  loginToFactory,
  openBalance,
  openSheet,
  publishSheet,
  sheetLine,
  stepSectors,
  stepTime,
} from "./catalog";
import { plant } from "./village";

/** O Kit Ninja com os produtos dele: 5 Bandanas, 10 Shurikens e 10 caixas no estoque, com o sufixo da execução. */
async function ninjaKit(page: Page) {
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
  // O kit só publica com a ficha de cada produto publicada (achado 3 do manual).
  const strip = await addCatalogItem(page.request, authorization, "part", {
    code: "TIR-" + suffix,
    name: "Tira " + suffix,
  });
  await stepSectors(page.request, authorization, ["Corte"]);
  const loose = { pieces: [{ partId: strip, quantity: 1, steps: [{ name: "Corte", parameters: [] }] }], materials: [] };
  for (const id of [bandana, shuriken]) await publishSheet(page.request, authorization, "/products/" + id, loose);
  await put("/sales/products/" + bandana + "/opening/" + randomUUID(), { quantity: 5 });
  await put("/sales/products/" + shuriken + "/opening/" + randomUUID(), { quantity: 10 });
  await put("/stock/materials/" + carton + "/opening/" + randomUUID(), { unitId: box, quantity: "10" });
  return { authorization, headers, suffix, put, bandana, shuriken, ninja, box, carton };
}

/**
 * Kit de produtos (ADR 0028): o Kit Ninja leva 1 Bandana e 2 Shurikens do estoque de acabados, 1 caixa e a Embalagem. A ficha
 * é montada na tela; a separação de 2 kits tira os produtos do disponível; conferidos, os 2 kits entram no estoque deles e os
 * produtos saem do físico.
 */
test("monta o kit com os produtos do estoque de acabados e o kit entra no estoque dele", async ({ page }) => {
  test.slow(); // Publica a ficha na tela, separa no Planejamento e confere antes de abrir o Estoque.
  const { authorization, suffix, put, shuriken, ninja } = await ninjaKit(page);
  const step = "Embalagem " + suffix;
  await stepSectors(page.request, authorization, [step]);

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
  await openSheet(page, "Kit", "KN-" + suffix, "Kit Ninja " + suffix);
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
  await expect(page.getByRole("heading", { name: "Kit Ninja " + suffix + " · V1" })).toBeVisible();
  await expect(sheetLine(page, "Shuriken " + suffix)).toHaveText(["Shuriken " + suffix, "2"]);
  await expect(page.getByRole("article").getByText("Roteiro do kit · " + step, { exact: true })).toBeVisible();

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
  await openBalance(page, shuriken);
  await expect(page.getByText("Usados em kits: 4 unidades.", { exact: true })).toBeVisible();
  await button("Voltar à lista").click();
  await openBalance(page, ninja);
  const physical = page.getByLabel("Saldos do item", { exact: true }).getByText("Físico", { exact: true });
  await expect(physical.locator("xpath=following-sibling::dd")).toHaveText("2 unidades");
});

/**
 * A1 (21/12/2026): os 2 kits separados passaram pela Embalagem e foram conferidos; a recontagem para 1 deixa 1 unidade
 * separada sem conferência depois do roteiro, e o encerramento a espera. A conferência aponta a perda dela (0 conferidas e
 * 1 perdida): "Por conferir" zera, os produtos voltam ao disponível de acabados e a OS encerra.
 */
test("a perda depois do roteiro devolve os produtos do kit e deixa a OS encerrar", async ({ page }) => {
  test.slow(); // Publica a ficha, separa, aponta e confere pela API antes de apontar a perda na tela.
  const { authorization, headers, put, bandana, shuriken, ninja, box, carton } = await ninjaKit(page);
  await stepSectors(page.request, authorization, ["Embalagem"]);
  await publishSheet(page.request, authorization, "/products/" + ninja, {
    pieces: [],
    materials: [{ materialId: carton, unitId: box, quantity: 1 }],
    productSteps: [{ name: "Embalagem", sectorId: "embalagem", parameters: [] }],
    bundleLines: [
      { productId: bandana, quantity: 1 },
      { productId: shuriken, quantity: 2 },
    ],
  });

  const orderId = randomUUID();
  const order = "/production-orders/" + orderId;
  await put(order, { productId: ninja, version: 1, quantity: 2 });
  const number = "OS-" + String((await put(order + "/release")).number).padStart(4, "0");
  await put("/planning/orders/" + orderId + "/separations/" + randomUUID(), { quantity: 2 });
  await finishRouting(page.request, authorization, plant + order);
  const receipt = randomUUID();
  await put(order + "/finished-receipts/" + receipt, { quantity: 2 });
  const recount = { receiptId: receipt, revision: 0, counted: 1, reason: "Contei de novo" };
  expect((await put(order + "/corrections/" + randomUUID(), recount)).state).toBe("applied");
  const closure = { reason: "Lote encerrado" };
  const refused = await page.request.put(plant + order + "/closure", { headers, data: closure });
  expect(refused.status()).toBe(409);

  const button = (name: string) => page.getByRole("button", { name, exact: true });
  const field = (name: string) => page.getByRole("spinbutton", { name, exact: true });
  await button("Ordens de produção").click();
  await page.getByRole("button", { name: new RegExp(number + "\\b") }).click();
  const receipts = page.getByRole("region", { name: "Conferência de acabados" });
  await button("Conferir produtos").click();
  await field("Unidades conferidas").fill("0");
  await field("Unidades perdidas").fill("1");
  await button("Confirmar entrada").click();
  await expect(
    receipts.getByText("Perda apontada de 1 unidade. Os produtos dela voltaram ao estoque de acabados.", {
      exact: true,
    }),
  ).toBeVisible();
  const row = (label: string) => receipts.getByText(label, { exact: true }).locator("xpath=following-sibling::dd");
  await expect(row("Por conferir")).toHaveText("0");
  await expect(row("Perdidas depois do roteiro")).toHaveText("1");

  const products = await (await page.request.get(plant + "/sales/products", { headers })).json();
  const available = (id: string) =>
    products.find((p: { productId: string }) => p.productId === id).balance.available as number;
  expect([available(bandana), available(shuriken)]).toEqual([4, 8]);
  await put(order + "/closure", closure);
});
