import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { addCatalogItem, countingUnit, loginToFactory, stepSectors } from "./catalog";

/**
 * Composição, Fase 2: a placa branca pintada do plano. 1 PL de placa crua (R$ 39,60) e 0,15 L de tinta (R$ 30,00 o L)
 * dão R$ 44,10 de materiais; 10 minutos de pintura a R$ 30,00 a hora dão R$ 5,00 de mão de obra.
 */
test("a ficha do subproduto calcula o custo por unidade no rascunho salvo e na versão publicada", async ({ page }) => {
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const suffix = randomUUID().slice(0, 8);
  const categoryId = await addCatalogItem(page.request, authorization, "category", {
    code: "MAD-" + suffix,
    name: "Madeira",
  });
  const plate = await countingUnit(page.request, authorization, "PL", "Placa");
  const liter = await countingUnit(page.request, authorization, "L", "Litro");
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
  const painted = await material("PBP", "Placa branca pintada", plate, true);
  const step = "Pintura " + suffix;
  await stepSectors(page.request, authorization, [step]);
  for (const [id, unitPrice] of [
    [raw, "39.60"],
    [paint, "30"],
  ]) {
    const price = await page.request.put("/api/units/eduk/purchases/prices/" + id, { headers, data: { unitPrice } });
    expect(price.ok(), await price.text()).toBe(true);
  }
  const rate = await page.request.put("/api/units/eduk/costs/stage-rates", { headers, data: { [step]: "30" } });
  expect(rate.ok(), await rate.text()).toBe(true);

  await page.getByRole("button", { name: "Engenharia", exact: true }).click();
  // O rótulo de um <select> embrulhado inclui o texto das opções no Playwright: o campo se acha pelo papel.
  const select = (name: string) => page.getByRole("combobox", { name, exact: true });
  await select("Ficha de").selectOption("subproduct");
  await select("Subproduto").selectOption(painted);
  const choose = async (index: number, code: string, name: string) => {
    await page
      .getByLabel("Matéria-prima do subproduto", { exact: true })
      .nth(index)
      .fill(code + "-" + suffix);
    await page.getByRole("button", { name: code + "-" + suffix + " · " + name + " " + suffix, exact: true }).click();
  };
  await choose(0, "MDF", "Placa crua");
  await page.getByRole("button", { name: "Adicionar matéria-prima" }).click();
  await choose(1, "TB", "Tinta branca");
  await page.getByLabel("Quantidade por unidade", { exact: true }).nth(1).fill("0.15");
  await page.getByLabel("Nova etapa", { exact: true }).fill(step);
  await page.getByRole("button", { name: "Incluir etapa", exact: true }).click();
  await page.getByLabel("Minutos por unidade em " + step, { exact: true }).fill("10");
  await page.getByRole("button", { name: "Salvar rascunho", exact: true }).click();

  const cost = page.getByRole("region", { name: "Custo por unidade" });
  await expect(cost.getByText("Custo do rascunho salvo", { exact: true })).toBeVisible();
  await expect(cost.getByRole("definition").last()).toHaveText("R$ 49,10");

  await page.getByRole("button", { name: "Publicar ficha", exact: true }).click();
  await expect(page.getByRole("heading", { name: "Placa branca pintada " + suffix + " · V1" })).toBeVisible();
  await expect(cost.getByText("Custo da V1", { exact: true })).toBeVisible();
  await expect(cost.getByRole("definition")).toHaveText(["R$ 44,10", "R$ 5,00", "R$ 49,10"]);
  await cost.getByRole("combobox", { name: "Custo dos materiais", exact: true }).selectOption("last");
  await expect(cost.getByRole("definition").last()).toHaveText("R$ 49,10");

  // Publicada a ficha, o custo do subproduto é calculado: Compras recusa o preço digitado.
  const typed = await page.request.put("/api/units/eduk/purchases/prices/" + painted, {
    headers,
    data: { unitPrice: "50" },
  });
  expect(typed.status()).toBe(409);
});
