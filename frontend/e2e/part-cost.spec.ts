import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { addCatalogItem, countingUnit, loginToFactory, stepCard, stepSectors, stepTime } from "./catalog";

/**
 * Composição, Fase 3: o Chalé leva 1/33 da placa branca pintada (subproduto de R$ 49,10, como no subproduct-cost.spec) e
 * 0,01 KG de cola (R$ 25,00 o KG; duas casas, ADR 0016): R$ 1,74 de materiais. O corte de 57 minutos rende 66 peças (0,863636 min a R$ 60,00 a
 * hora) e a montagem leva 2 minutos a R$ 30,00 a hora: R$ 1,86 de mão de obra e R$ 3,60 por peça.
 */
test("a ficha da peça com subproduto e matéria-prima mostra o custo por peça no rascunho e na versão publicada", async ({
  page,
}) => {
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const unit = "/api/units/eduk";
  const suffix = randomUUID().slice(0, 8);
  const categoryId = await addCatalogItem(page.request, authorization, "category", {
    code: "MAD-" + suffix,
    name: "Madeira",
  });
  const plate = await countingUnit(page.request, authorization, "PL", "Placa");
  const liter = await countingUnit(page.request, authorization, "L", "Litro");
  const kilo = await countingUnit(page.request, authorization, "KG", "Quilo");
  const material = (code: string, name: string, unitId: string, isSubproduct = false) =>
    addCatalogItem(page.request, authorization, "material", {
      code: code + "-" + suffix,
      name: name + " " + suffix,
      categoryId,
      unitId,
      isSubproduct,
    });
  const raw = await material("MDF", "Placa crua", plate);
  const paint = await material("TB", "Tinta branca", liter);
  const glue = await material("COLA", "Cola", kilo);
  const painted = await material("PBP", "Placa branca pintada", plate, true);
  await addCatalogItem(page.request, authorization, "part", {
    code: "CHA-" + suffix,
    name: "Chalé " + suffix,
  });
  const [painting, cutting, assembly] = ["Pintura", "Corte", "Montagem"].map((step) => step + " " + suffix);
  await stepSectors(page.request, authorization, [painting, cutting, assembly]);
  for (const [id, unitPrice] of [
    [raw, "39.60"],
    [paint, "30"],
    [glue, "25"],
  ]) {
    const price = await page.request.put(unit + "/purchases/prices/" + id, { headers, data: { unitPrice } });
    expect(price.ok(), await price.text()).toBe(true);
  }
  const rates = { [painting]: "30", [cutting]: "60", [assembly]: "30" };
  const rate = await page.request.put(unit + "/costs/stage-rates", { headers, data: rates });
  expect(rate.ok(), await rate.text()).toBe(true);
  const subproduct = await page.request.post(unit + "/subproducts/" + painted + "/drafts", {
    headers,
    data: {
      materials: [
        { materialId: raw, unitId: plate, perUnit: 1 },
        { materialId: paint, unitId: liter, perUnit: 0.15 },
      ],
      steps: [painting],
      stageMinutes: { [painting]: 10 },
    },
  });
  expect(subproduct.ok(), await subproduct.text()).toBe(true);
  const draft = (await subproduct.json()) as { id: string; revision: number };
  const published = await page.request.post(unit + "/subproducts/" + painted + "/drafts/" + draft.id + "/publication", {
    headers,
    data: { revision: draft.revision },
  });
  expect(published.ok(), await published.text()).toBe(true);

  await page.getByRole("button", { name: "Engenharia", exact: true }).click();
  const select = (name: string) => page.getByRole("combobox", { name, exact: true });
  // Campo pelo rótulo: os decimais (AmountInput) e os inteiros (IntegerInput) são textbox, não spinbutton.
  const field = (name: string) => page.getByLabel(name, { exact: true });
  await page.getByRole("tab", { name: "Peça", exact: true }).click();
  await page.getByRole("textbox", { name: "Peça", exact: true }).fill("CHA-" + suffix);
  await page.getByRole("button", { name: "CHA-" + suffix + " · Chalé " + suffix, exact: true }).click();
  const choose = async (index: number, code: string, name: string) => {
    await page
      .getByRole("textbox", { name: "Insumo da peça", exact: true })
      .nth(index)
      .fill(code + "-" + suffix);
    await page.getByRole("button", { name: code + "-" + suffix + " · " + name + " " + suffix, exact: true }).click();
  };
  await choose(0, "PBP", "Placa branca pintada");
  await page.getByRole("radio", { name: "Rendimento", exact: true }).check();
  await field("1 PL rende").fill("33");
  await field("sai de").fill("2");
  await page.getByRole("button", { name: "Adicionar insumo", exact: true }).click();
  await choose(1, "COLA", "Cola");
  await field("Quantidade por peça").fill("0,01");
  for (const step of [cutting, assembly]) {
    await page.getByRole("textbox", { name: "Nova etapa", exact: true }).fill(step);
    await page.getByRole("button", { name: "Incluir etapa", exact: true }).click();
  }
  await select("Consumido em").nth(1).selectOption(assembly);
  await stepTime(page, cutting, "57");
  await stepCard(page, cutting).getByLabel("Tempo a cada (peças)", { exact: true }).fill("66");
  await stepTime(page, assembly, "2");
  await page.getByRole("button", { name: "Salvar rascunho", exact: true }).click();

  const cost = page.getByRole("region", { name: "Custo por peça" });
  await expect(cost.getByText("Custo do rascunho salvo", { exact: true })).toBeVisible();
  await expect(cost.getByRole("definition").last()).toHaveText("R$ 3,60");

  await page.getByRole("button", { name: "Publicar ficha", exact: true }).click();
  await expect(page.getByRole("heading", { name: "Chalé " + suffix + " · V1" })).toBeVisible();
  await expect(cost.getByText("Custo da V1", { exact: true })).toBeVisible();
  await expect(cost.getByRole("definition")).toHaveText(["R$ 1,74", "R$ 1,86", "R$ 3,60"]);
});
