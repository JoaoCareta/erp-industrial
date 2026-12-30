import { randomUUID } from "node:crypto";
import { expect, type APIRequestContext } from "@playwright/test";
import { addCatalogItem, countingUnit, stepSectors } from "./catalog";

export const productName = "Vila Natalina 1 -Vermelha (Montagem Interna)";
export const plant = "/api/units/eduk";

/**
 * Workbook fixture: Estrutura Roteiros rows 7–18, Ficha Tecnica (BOM) row 5, Planejamento Laser PCP C3:C4. The legacy body
 * keeps the route and the old laser block on each piece line, which the server translates (ADR 0023), and the plates as
 * product materials. [byPart] publishes instead one part sheet per piece (the plate it yields from and the cut time per
 * cycle, the box on the final assembly) and a product made only of parts (composição, 4.8).
 */
export async function prepareVillage(request: APIRequestContext, authorization: string, byPart = false) {
  const prefix = "VILA-" + randomUUID().slice(0, 8);
  const headers = { authorization };
  const item = (kind: string, code: string, name: string, links: Record<string, string> = {}) =>
    addCatalogItem(request, authorization, kind, { code: prefix + "-" + code, name, ...links });
  const publishPart = async (partId: string, sheet: Record<string, unknown>) => {
    const path = plant + "/parts/" + partId + "/drafts";
    const created = await request.post(path, { headers, data: sheet });
    expect(created.ok(), await created.text()).toBe(true);
    const { id, revision } = await created.json();
    const published = await request.post(path + "/" + id + "/publication", { headers, data: { revision } });
    expect(published.ok(), await published.text()).toBe(true);
  };
  const productId = await item("product", "VM", productName);
  const plates = await countingUnit(request, authorization, "PL", "Placa");
  const boxes = await countingUnit(request, authorization, "CX", "Caixa");
  const wood = await item("category", "MDF", "MDF");
  const packaging = await item("category", "EMB", "Embalagem");
  const materials: { materialId: string; unitId: string; quantity: string }[] = [];
  const stock: { materialId: string; unitId: string; path: string; opening: string; reserved: string }[] = [];
  const ids: Record<string, string> = {};
  // ADR 0016: a ficha digitada tem duas casas; os 0,13333 e 0,0164 da planilha entram como 0,13 e 0,02 por kit.
  const rows = [
    ["BR", "Placa MDF 2,5mm UF Branca", "0.2", plates, wood, "100", "30"],
    ["VM", "Placa MDF 2,5mm UF Vermelha", "0.13", plates, wood, "100", "19.5"],
    ["VD", "Placa MDF 2,5mm UF Verde", "0.02", plates, wood, "100", "3"],
    ["CX", "Caixa 29x18x11", "1", boxes, packaging, "150", "150"],
  ] as const;
  // Um cadastro por vez, na ordem das linhas: os códigos e as listas seguem a planilha.
  await rows.reduce(async (previous, [code, name, perKit, unitId, categoryId, opening, reserved]) => {
    await previous;
    const materialId = await item("material", code, name, { categoryId, unitId });
    const path = plant + "/stock/materials/" + materialId;
    const response = await request.put(path + "/opening/" + randomUUID(), {
      headers,
      data: { unitId, quantity: opening },
    });
    expect(response.ok()).toBe(true);
    ids[code] = materialId;
    materials.push({ materialId, unitId, quantity: perKit });
    stock.push({ materialId, unitId, path, opening, reserved });
  }, Promise.resolve());
  const pieces = [];
  const cutting = ["Corte Laser", "Limpeza", "Emb. Parcial"];
  const finalSteps = ["Checklist", "Embalagem Final", "Etiquetagem"];
  // As etapas seguem em texto (formato antigo) e acham o setor pelo nome.
  await stepSectors(request, authorization, [...cutting, ...finalSteps]);
  const lines = [
    ["Casinha Branca", 2, 49, 57],
    ["Casinha Vermelha", 2, 68, 57],
    ["Moinho Branco", 1, 16, 93],
    ["Moinho Vermelho", 1, 30, 95],
    ["Igreja Branca", 1, 15, 57],
    ["Igreja Vermelha", 1, 56, 94],
    ["Chalé A Branca", 1, 33, 60],
    ["Chalé A Vermelha", 1, 49, 93],
    ["Chalé B Branca", 1, 52, 74],
    ["Chalé B Vermelha", 1, 70, 80],
    ["Arvore Verde", 2, 61, 54],
  ] as const;
  await lines.reduce(async (previous, [name, quantity, piecesPerPlate, minutesPerCut]) => {
    await previous;
    const partId = await item("part", String(pieces.length + 1), name);
    if (byPart) {
      const color = ["BR", "VD", "VM"][["Branc", "Verde", "Vermelh"].findIndex((word) => name.includes(word))];
      const plate = { materialId: ids[color], unitId: plates, piecesPerUnit: piecesPerPlate, unitsPerCycle: 2 };
      const time = { kind: "time", name: "Tempo de corte", minutes: minutesPerCut, every: piecesPerPlate * 2 };
      const steps = cutting.map((step) => (step === "Corte Laser" ? { name: step, parameters: [time] } : step));
      await publishPart(partId, { inputs: [plate], steps });
      pieces.push({ partId, quantity });
      return;
    }
    pieces.push({
      partId,
      quantity,
      steps: cutting,
      thicknessMm: 2.5,
      piecesPerPlate,
      piecesPerCut: piecesPerPlate * 2,
      minutesPerCut,
    });
  }, Promise.resolve());
  const finalAssembly = await item("part", "FINAL", "[MONTAGEM FINAL]");
  if (byPart) {
    const box = { materialId: ids.CX, unitId: boxes, perPiece: 1 };
    await publishPart(finalAssembly, { inputs: [box], steps: finalSteps });
    pieces.push({ partId: finalAssembly, quantity: 1 });
  } else pieces.push({ partId: finalAssembly, quantity: 1, steps: finalSteps });
  const drafts = plant + "/products/" + productId + "/drafts";
  const draft = await request.post(drafts, { headers, data: { pieces, materials: byPart ? [] : materials } });
  expect(draft.ok()).toBe(true);
  const publication = await request.post(drafts + "/" + (await draft.json()).id + "/publication", {
    headers,
    data: { revision: 1 },
  });
  expect(await publication.json()).toBe(1);
  return { productId, productCode: prefix + "-VM", stock };
}
