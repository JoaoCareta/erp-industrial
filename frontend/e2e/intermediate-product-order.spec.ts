import { randomUUID } from "node:crypto";
import { expect, test, type APIResponse, type Page } from "@playwright/test";
import { addCatalogItem, countingUnit, finishRouting, loginToFactory } from "./catalog";

/**
 * Composição, 6.3: a OS de 100 kits liberada com falta de Placa branca pintada, que é produto intermediário com ficha publicada. A peça
 * sai 10 por placa e o corte leva 2 placas: o lote pede 10 PL, o estoque tem 6 e faltam 4.
 */
const plant = "/api/units/eduk";
const orders = plant + "/production-orders";

async function ok(response: Promise<APIResponse>) {
  const result = await response;
  expect(result.ok(), await result.text()).toBe(true);
  return result.json();
}

async function prepare(page: Page) {
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const suffix = randomUUID().slice(0, 8);
  const add = (kind: string, code: string, name: string, extra: Record<string, unknown> = {}) =>
    addCatalogItem(page.request, authorization, kind, {
      code: code + "-" + suffix,
      name: name + " " + suffix,
      ...extra,
    });
  const categoryId = await add("category", "MAD", "Madeira");
  const plate = await countingUnit(page.request, authorization, "PL", "Placa");
  const liter = await countingUnit(page.request, authorization, "L", "Litro");
  const raw = await add("material", "MDF", "Placa crua", { categoryId, unitId: plate });
  const paint = await add("material", "TB", "Tinta branca", { categoryId, unitId: liter });
  const painted = await add("material", "PBP", "Placa branca pintada", {
    categoryId,
    unitId: plate,
    isIntermediateProduct: true,
  });
  const partId = await add("part", "CHA", "Chalé");
  const productId = await add("product", "KIT", "Kit pintado");
  const publish = async (path: string, data: object) => {
    const draft = await ok(page.request.post(path + "/drafts", { headers, data }));
    await ok(page.request.post(path + "/drafts/" + draft.id + "/publication", { headers, data: { revision: 1 } }));
  };
  const lines = [
    { materialId: raw, unitId: plate, perUnit: 1 },
    { materialId: paint, unitId: liter, perUnit: 0.15 },
  ];
  await publish(plant + "/intermediate-products/" + painted, {
    materials: lines,
    steps: ["Pintura"],
    stageMinutes: { Pintura: 10 },
  });
  const cut = {
    inputs: [{ materialId: painted, unitId: plate, plate: true }],
    steps: ["Corte Laser"],
    piecesPerPlate: 10,
  };
  await publish(plant + "/parts/" + partId, { ...cut, minutesPerCut: 2 });
  await publish(plant + "/products/" + productId, { pieces: [{ partId, quantity: 1 }], materials: [] });
  const open = (materialId: string, unitId: string, quantity: string) =>
    ok(
      page.request.put(plant + "/stock/materials/" + materialId + "/opening/" + randomUUID(), {
        headers,
        data: { unitId, quantity },
      }),
    );
  await Promise.all([open(painted, plate, "6"), open(raw, plate, "4"), open(paint, liter, "1")]);
  const kits = orders + "/" + randomUUID();
  const created = await ok(page.request.put(kits, { headers, data: { productId, version: 1, quantity: 100 } }));
  await ok(page.request.put(kits + "/release", { headers, data: { withShortage: true } }));
  const kitNumber = "OS-" + String(created.number).padStart(4, "0");
  return { authorization, headers, painted, suffix, kitNumber };
}

async function openOrder(page: Page, number: string) {
  await page.getByRole("button", { name: "Ordens de produção", exact: true }).click();
  await page.getByRole("button", { name: new RegExp(number + "\\b") }).click();
}

test("a falta de 4 PL de placa pintada cria pela OS de kits a OS de produto intermediário de 4 PL", async ({
  page,
}) => {
  test.slow(); // Publica três fichas e abre três saldos antes da tela.
  const { suffix, kitNumber } = await prepare(page);
  await openOrder(page, kitNumber);
  const shortage = page.getByRole("region", { name: "Faltam materiais" });
  await expect(shortage).toContainText("4 PL de Placa branca pintada " + suffix);
  await shortage.getByRole("button", { name: "Criar OS de produto intermediário (4 PL)", exact: true }).click();
  await expect(page.getByRole("heading", { name: "Nova ordem de produção" })).toBeVisible();
  await expect(page.getByLabel("Quantidade a produzir (PL)")).toHaveValue("4");
  await page.getByRole("button", { name: "Criar OS", exact: true }).click();
  await expect(page.getByText("Rascunho", { exact: true })).toBeVisible();
  await expect(page.getByText("Placa branca pintada " + suffix).first()).toBeVisible();
});

test("as 4 PL que a OS de produto intermediário põe no estoque tiram o aviso de falta da OS de kits", async ({
  page,
}) => {
  test.slow(); // Publica três fichas, abre três saldos e produz a OS de produto intermediário antes da tela.
  const { authorization, headers, painted, kitNumber } = await prepare(page);
  const id = randomUUID();
  const path = orders + "/" + id;
  await ok(page.request.put(path, { headers, data: { productId: painted, version: 1, quantity: 4 } }));
  await ok(page.request.put(path + "/release", { headers }));
  await finishRouting(page.request, authorization, path);
  const estimate = { unitCost: "49.10", source: "Ficha do produto intermediário V1" };
  await ok(page.request.put(plant + "/costs/internal-orders/" + id + "/estimate", { headers, data: estimate }));
  await ok(page.request.put(path + "/finished-receipts/" + randomUUID(), { headers, data: { quantity: 4, lost: 0 } }));
  await openOrder(page, kitNumber);
  await expect(page.getByRole("heading", { name: "Reserva confirmada", exact: true })).toBeVisible();
  await expect(page.getByRole("region", { name: "Faltam materiais" })).toHaveCount(0);
  await expect(page.getByText(/Liberada com falta/)).toHaveCount(0);
});
