import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { addCatalogItem, countingUnit, loginToFactory, stepSectors, stepTime } from "./catalog";
import { plant } from "./village";

/**
 * O pedido do cliente: "1 GL rende 270 placas", no lugar da fração 0,0037. A conta é exata: o galão de R$ 2.700,00 dá R$ 10,00
 * por placa (0,0037 GL daria R$ 9,99) e a OS de 10 placas reserva 0,037037 GL, e não o galão inteiro. No meio do caminho, a
 * ficha reaberta diz que veio de um rascunho salvo e o que já estava preenchido.
 */
test("a tinta por rendimento custa e reserva a fração exata, e o rascunho reaberto se identifica", async ({ page }) => {
  test.slow(); // Grava, reabre e publica a ficha na tela antes de abrir a OS.
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const suffix = randomUUID().slice(0, 8);
  const item = (kind: string, code: string, name: string, links: Record<string, string | boolean> = {}) =>
    addCatalogItem(page.request, authorization, kind, {
      code: code + "-" + suffix,
      name: name + " " + suffix,
      ...links,
    });
  const categoryId = await item("category", "TINTAS", "Tintas");
  const plate = await countingUnit(page.request, authorization, "PL", "Placa");
  const gallon = await countingUnit(page.request, authorization, "GL", "Galão");
  const raw = await item("material", "CRU", "Placa crua", { categoryId, unitId: plate });
  const latex = await item("material", "LATEX", "Tinta látex", { categoryId, unitId: gallon });
  const painted = await item("material", "AZUL", "Placa azul", { categoryId, unitId: plate, isSubproduct: true });
  const step = "Pintura " + suffix;
  await stepSectors(page.request, authorization, [step]);
  const put = async (path: string, data?: object) => {
    const response = await page.request.put(plant + path, { headers, data });
    expect(response.ok(), await response.text()).toBe(true);
    return response;
  };
  await put("/purchases/prices/" + raw, { unitPrice: "10" });
  await put("/purchases/prices/" + latex, { unitPrice: "2700" });
  await put("/costs/stage-rates", { [step]: "30" });
  await put("/stock/materials/" + raw + "/opening/" + randomUUID(), { unitId: plate, quantity: "10" });
  await put("/stock/materials/" + latex + "/opening/" + randomUUID(), { unitId: gallon, quantity: "1" });

  const button = (name: string) => page.getByRole("button", { name, exact: true });
  const select = (name: string) => page.getByRole("combobox", { name, exact: true });
  const openSheet = async () => {
    await button("Engenharia").click();
    await select("Ficha de").selectOption("subproduct");
    await select("Subproduto").selectOption(painted);
  };
  const choose = async (index: number, code: string, name: string) => {
    await page
      .getByLabel("Matéria-prima do subproduto", { exact: true })
      .nth(index)
      .fill(code + "-" + suffix);
    await button(code + "-" + suffix + " · " + name + " " + suffix).click();
  };
  const notice = page.getByRole("note", { name: "Rascunho salvo", exact: true });
  await openSheet();
  await expect(page.getByRole("heading", { name: "Composição do subproduto" })).toBeVisible();
  await expect(notice).toHaveCount(0);
  await choose(0, "CRU", "Placa crua");
  await button("Adicionar matéria-prima").click();
  await choose(1, "LATEX", "Tinta látex");
  const paint = page.getByRole("group", { name: "Matéria-prima 2", exact: true });
  await paint.getByRole("radio", { name: "Rendimento", exact: true }).check();
  await paint.getByLabel("1 GL rende", { exact: true }).fill("270");
  await expect(paint.getByText("placas", { exact: true })).toBeVisible();
  await expect(paint.getByText("= 0,0037 GL por placa", { exact: true })).toBeVisible();
  await page.getByLabel("Nova etapa", { exact: true }).fill(step);
  await button("Incluir etapa").click();
  await stepTime(page, step, "10");
  await button("Salvar rascunho").click();
  await expect(page.getByText("Rascunho salvo.", { exact: true })).toBeVisible();

  await page.reload();
  await openSheet();
  await expect(notice).toContainText("Esta ficha é um rascunho salvo em ");
  await expect(notice.getByRole("listitem")).toHaveText([
    "Matérias-primas: Placa crua " + suffix + ", Tinta látex " + suffix,
    "Etapas: " + step,
  ]);
  await expect(paint.getByLabel("1 GL rende", { exact: true })).toHaveValue("270");
  await button("Publicar ficha").click();
  await expect(page.getByRole("heading", { name: "Placa azul " + suffix + " · V1" })).toBeVisible();
  await expect(page.getByText("1 GL a cada 270 placas")).toBeVisible();
  const cost = page.getByRole("region", { name: "Custo por unidade" });
  await expect(cost.getByRole("definition")).toHaveText(["R$ 20,00", "R$ 5,00", "R$ 25,00"]);

  const order = "/production-orders/" + randomUUID();
  await put(order, { productId: painted, version: 1, quantity: 10 });
  await put(order + "/release");
  const balance = await page.request.get(plant + "/stock/materials/" + latex, { headers });
  expect(await balance.json()).toMatchObject({ physical: "1", reserved: "0.037037", available: "0.962963" });
});
