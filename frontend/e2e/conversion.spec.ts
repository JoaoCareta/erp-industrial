import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { addCatalogItem, countingUnit, loginToFactory, stepSectors } from "./catalog";

/**
 * Composição, 4.7: a Vila no formato antigo tem o Chalé com corte e montagem na linha (3 por kit, 2 minutos de montagem por
 * kit) e a placa branca pintada como item direto. "Converter para fichas de peça" cria o rascunho da ficha do Chalé, com a
 * placa distribuída nela, o corte antigo nos campos do cliente (ADR 0023) e 0,67 minuto de montagem por peça (duas casas, ADR 0016), e o da Vila; nenhuma versão é publicada.
 */
test("a conversão assistida cria os rascunhos das fichas das peças sem publicar", async ({ page }) => {
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const unit = "/api/units/eduk";
  const suffix = randomUUID().slice(0, 8);
  const categoryId = await addCatalogItem(page.request, authorization, "category", {
    code: "MAD-" + suffix,
    name: "Madeira",
  });
  const plate = await countingUnit(page.request, authorization, "PL", "Placa");
  const board = await addCatalogItem(page.request, authorization, "material", {
    code: "PBP-" + suffix,
    name: "Placa branca pintada " + suffix,
    categoryId,
    unitId: plate,
  });
  const chalet = await addCatalogItem(page.request, authorization, "part", {
    code: "CHA-" + suffix,
    name: "Chalé " + suffix,
  });
  const village = await addCatalogItem(page.request, authorization, "product", {
    code: "VN2-" + suffix,
    name: "Vila Natalina " + suffix,
  });
  const [cutting, assembly] = ["Corte", "Montagem"].map((step) => step + " " + suffix);
  await stepSectors(page.request, authorization, [cutting, assembly]);
  const created = await page.request.post(unit + "/products/" + village + "/drafts", {
    headers,
    data: {
      pieces: [
        {
          partId: chalet,
          quantity: 3,
          steps: [cutting, assembly],
          stageMinutes: { [assembly]: 2 },
          piecesPerPlate: 33,
          minutesPerCut: 6.6,
        },
      ],
      materials: [{ materialId: board, quantity: 0.1, unitId: plate }],
    },
  });
  expect(created.ok(), await created.text()).toBe(true);
  const draft = (await created.json()) as { id: string; revision: number };
  const published = await page.request.post(unit + "/products/" + village + "/drafts/" + draft.id + "/publication", {
    headers,
    data: { revision: draft.revision },
  });
  expect(published.ok(), await published.text()).toBe(true);

  await page.getByRole("button", { name: "Engenharia", exact: true }).click();
  await page.getByRole("combobox", { name: "Produto pai", exact: true }).selectOption(village);
  await page.getByRole("button", { name: "Converter para fichas de peça", exact: true }).click();
  const form = page.getByRole("form", { name: "Converter para fichas de peça" });
  const part = form.getByRole("group", { name: "Chalé " + suffix + " · 3 por unidade", exact: true });
  await part.getByRole("button", { name: "Adicionar insumo", exact: true }).click();
  await part.getByRole("textbox", { name: "Insumo da peça", exact: true }).fill("PBP-" + suffix);
  await part.getByRole("button", { name: "PBP-" + suffix + " · Placa branca pintada " + suffix, exact: true }).click();
  await part.getByRole("radio", { name: "Rendimento", exact: true }).check();
  await part.getByLabel("1 PL rende", { exact: true }).fill("33");
  await part.getByLabel("sai de", { exact: true }).fill("2");
  const item = form.getByRole("group", {
    name: "Placa branca pintada " + suffix + " · 0,1 PL por unidade",
    exact: true,
  });
  await item.getByRole("radio", { name: "Distribuir nas peças", exact: true }).check();
  await form.getByRole("button", { name: "Criar rascunhos", exact: true }).click();

  await expect(page.getByText("Rascunhos criados: publique a ficha de cada peça e depois a do produto.")).toBeVisible();
  await expect(page.getByRole("button", { name: "Retomar rascunho", exact: true })).toBeVisible();
  const versions = await page.request.get(unit + "/products/" + village + "/versions", { headers });
  expect(await versions.json()).toEqual([1]);
  const partDraft = await page.request.get(unit + "/parts/" + chalet + "/draft", { headers });
  type Step = { name: string; parameters: { kind: string; minutes?: number; every?: number }[] };
  const { draft: open } = (await partDraft.json()) as { draft: { sheet: { steps: Step[] } } };
  const times = (name: string) => open.sheet.steps.find((step) => step.name === name)?.parameters;
  // Os 2 min por kit da montagem, ÷ 3 Chalés, viram o Tempo da etapa; o corte volta de 22 kits para as 66 peças do ciclo.
  expect(times(assembly)).toMatchObject([{ kind: "time", minutes: 0.67 }]);
  expect(times(cutting)).toMatchObject([{ kind: "time", minutes: 6.6, every: 66 }]);
});
