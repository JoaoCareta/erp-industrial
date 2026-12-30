import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { addCatalogItem, countingUnit, loginToFactory, openSheet, stepSectors, stepTime } from "./catalog";
import { plant } from "./village";

/**
 * O caso do cliente (ADR 0027): com o produto intermediário do estoque ele faz outro. A placa branca custa R$ 49,10; a verde, feita de uma
 * branca, 0,10 L de tinta a R$ 60,00 e 10 minutos de pintura, R$ 60,10. A OS de 4 verdes com 1 branca no estoque pede a OS de 3
 * brancas, e a branca não pode ser feita da verde.
 */
test("a placa verde feita da branca custa os dois níveis, falta na OS e abre a OS da branca", async ({ page }) => {
  test.slow(); // Publica uma ficha pela API e outra na tela antes de abrir a OS.
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const suffix = randomUUID().slice(0, 8);
  const send = async (method: "put" | "post", path: string, data?: object) => {
    const response = await page.request[method](plant + path, { headers, data });
    expect(response.ok(), await response.text()).toBe(true);
    const body = await response.text();
    return body ? JSON.parse(body) : null;
  };
  const categoryId = await addCatalogItem(page.request, authorization, "category", {
    code: "PLACAS-" + suffix,
    name: "Placas " + suffix,
  });
  const plate = await countingUnit(page.request, authorization, "PL", "Placa");
  const liter = await countingUnit(page.request, authorization, "L", "Litro");
  const material = (code: string, name: string, unitId: string, isIntermediateProduct = false) =>
    addCatalogItem(page.request, authorization, "material", {
      code: code + "-" + suffix,
      name: name + " " + suffix,
      categoryId,
      unitId,
      isIntermediateProduct,
    });
  const raw = await material("CRU", "Placa crua", plate);
  const whitePaint = await material("TB", "Tinta branca", liter);
  const greenPaint = await material("TV", "Tinta verde", liter);
  const white = await material("PBP", "Placa branca", plate, true);
  const green = await material("PVP", "Placa verde", plate, true);
  const step = "Pintura " + suffix;
  await stepSectors(page.request, authorization, [step]);
  await send("put", "/costs/stage-rates", { [step]: "30" });
  for (const [id, unitId, unitPrice] of [
    [raw, plate, "39.60"],
    [whitePaint, liter, "30"],
    [greenPaint, liter, "60"],
  ])
    await send("put", "/purchases/prices/" + id, { unitId, unitPrice });
  const draft = await send("post", "/intermediate-products/" + white + "/drafts", {
    materials: [
      { materialId: raw, unitId: plate, perUnit: 1 },
      { materialId: whitePaint, unitId: liter, perUnit: 0.15 },
    ],
    steps: [step],
    stageMinutes: { [step]: 10 },
  });
  await send("post", "/intermediate-products/" + white + "/drafts/" + draft.id + "/publication", { revision: 1 });

  const button = (name: string) => page.getByRole("button", { name, exact: true });
  const input = page.getByLabel("Insumo do produto intermediário", { exact: true });
  const choose = async (index: number, code: string, name: string) => {
    await input.nth(index).fill(code + "-" + suffix);
    await button(code + "-" + suffix + " · " + name + " " + suffix).click();
  };
  await button("Engenharia").click();
  await openSheet(page, "Produto intermediário", "PVP-" + suffix, "Placa verde " + suffix);
  await choose(0, "PBP", "Placa branca");
  await button("Adicionar insumo").click();
  await choose(1, "TV", "Tinta verde");
  await page.getByLabel("Quantidade por unidade", { exact: true }).nth(1).fill("0.10");
  await page.getByLabel("Nova etapa", { exact: true }).fill(step);
  await button("Incluir etapa").click();
  await stepTime(page, step, "10");
  await button("Publicar ficha").click();
  await expect(page.getByRole("heading", { name: "Placa verde " + suffix + " · V1" })).toBeVisible();
  const cost = page.getByRole("region", { name: "Custo por unidade" });
  await expect(cost.getByRole("definition")).toHaveText(["R$ 55,10", "R$ 5,00", "R$ 60,10"]);

  // A branca feita da verde fecharia o ciclo: o rascunho salva e a publicação diz por quê.
  await openSheet(page, "Produto intermediário", "PBP-" + suffix, "Placa branca " + suffix);
  await button("Editar composição").click();
  await choose(0, "PVP", "Placa verde");
  await button("Publicar ficha").click();
  await expect(page.getByText("A ficha forma um ciclo com outra ficha publicada.", { exact: true })).toBeVisible();

  await send("put", "/stock/materials/" + white + "/opening/" + randomUUID(), { unitId: plate, quantity: "1" });
  await send("put", "/stock/materials/" + greenPaint + "/opening/" + randomUUID(), { unitId: liter, quantity: "1" });
  const order = "/production-orders/" + randomUUID();
  const created = await send("put", order, { productId: green, version: 1, quantity: 4 });
  await send("put", order + "/release", { withShortage: true });
  await button("Ordens de produção").click();
  await page.getByRole("button", { name: new RegExp("OS-" + String(created.number).padStart(4, "0") + "\\b") }).click();
  const shortage = page.getByRole("region", { name: "Faltam materiais" });
  await expect(shortage).toContainText("3 PL de Placa branca " + suffix);
  await shortage.getByRole("button", { name: "Criar OS de produto intermediário (3 PL)", exact: true }).click();
  await expect(page.getByLabel("Quantidade a produzir (PL)")).toHaveValue("3");
  await button("Criar OS").click();
  await expect(page.getByText("Rascunho", { exact: true })).toBeVisible();
  await expect(page.getByText("Placa branca " + suffix).first()).toBeVisible();
});
