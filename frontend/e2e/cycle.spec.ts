import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import {
  addCatalogItem,
  countingUnit,
  loginToFactory,
  openSheet,
  publishSheet,
  stepCard,
  stepSectors,
  stepTime,
} from "./catalog";
import { plant } from "./village";

/**
 * Tempo por ciclo e rendimento (ADR 0022): as Tiras Laterais só com os campos do setor. 45 minutos
 * a cada 1.700 peças a R$ 3.400,00 a hora dão R$ 1,50 por peça (0,03 min daria R$ 1,70) e 1 PL de R$ 8.500,00 que rende
 * 850 peças dá R$ 10,00 (0,0012 PL daria R$ 10,20). A OS de 3 kits reserva o ciclo inteiro, 2 PL, e planeja 1 ciclo.
 */
test("a peça só com os campos do setor reserva por ciclo, custa a fração exata e entra no planejamento", async ({
  page,
}) => {
  test.slow(); // Publish the part on the screen and the product by the API before opening the order.
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const suffix = randomUUID().slice(0, 8);
  const item = (kind: string, code: string, name: string, links: Record<string, string> = {}) =>
    addCatalogItem(page.request, authorization, kind, {
      code: code + "-" + suffix,
      name: name + " " + suffix,
      ...links,
    });
  const unitId = await countingUnit(page.request, authorization, "PL", "Placa");
  const board = await item("material", "PLC", "Placa crua", {
    categoryId: await item("category", "MAD", "Madeira"),
    unitId,
  });
  const strips = await item("part", "TIRAS", "Tiras Laterais");
  const productId = await item("product", "KIT", "Kit das tiras");
  const step = "Corte das tiras " + suffix;
  await stepSectors(page.request, authorization, [step]);
  const put = async (path: string, data?: object) => {
    const response = await page.request.put(plant + path, { headers, data });
    expect(response.ok(), await response.text()).toBe(true);
    return response;
  };
  await put("/purchases/prices/" + board, { unitId, unitPrice: "8500" });
  await put("/costs/stage-rates", { [step]: "3400" });
  await put("/stock/materials/" + board + "/opening/" + randomUUID(), { unitId, quantity: "10" });

  const button = (name: string) => page.getByRole("button", { name, exact: true });
  const field = (name: string) => page.getByLabel(name, { exact: true });
  await button("Engenharia").click();
  await openSheet(page, "Peça", "TIRAS-" + suffix, "Tiras Laterais " + suffix);
  await page.getByRole("combobox", { name: "Insumo da peça", exact: true }).fill("PLC-" + suffix);
  await button("PLC-" + suffix + " · Placa crua " + suffix).click();
  await page.getByRole("radio", { name: "Rendimento", exact: true }).check();
  await field("1 PL rende").fill("850");
  await field("sai de").fill("2");
  await expect(page.getByText("= 0,0012 PL por peça", { exact: true })).toBeVisible();
  await page.getByRole("textbox", { name: "Nova etapa", exact: true }).fill(step);
  await button("Incluir etapa").click();
  await stepTime(page, step, "45");
  await expect(stepCard(page, step).getByText("= 45 min por peça", { exact: true })).toBeVisible();
  const every = stepCard(page, step).getByLabel("Tempo a cada (peças)", { exact: true });
  // Com os parâmetros recolhidos, o campo recusado reabre o grupo e recebe o foco.
  await every.fill("4,5");
  await page.getByText("Parâmetros de " + step, { exact: true }).click();
  await expect(every).toBeHidden();
  await button("Publicar ficha").click();
  await expect(every).toBeFocused();
  await every.fill("1700");
  await expect(stepCard(page, step).getByText("= 0,0265 min por peça", { exact: true })).toBeVisible();
  await button("Publicar ficha").click();
  await expect(page.getByRole("heading", { name: "Tiras Laterais " + suffix + " · V1" })).toBeVisible();
  const cost = page.getByRole("region", { name: "Custo por peça" });
  await expect(cost.getByRole("definition")).toHaveText(["R$ 10,00", "R$ 1,50", "R$ 11,50"]);

  await publishSheet(page.request, authorization, "/products/" + productId, {
    pieces: [{ partId: strips, quantity: 1 }],
    materials: [],
  });
  const order = "/production-orders/" + randomUUID();
  await put(order, { productId, version: 1, quantity: 3 });
  const release = await put(order + "/release");
  const number = "OS-" + String((await release.json()).number).padStart(4, "0");
  const balance = await page.request.get(plant + "/stock/materials/" + board, { headers });
  expect(await balance.json()).toMatchObject({ physical: "10", reserved: "2", available: "8" });

  await page.reload();
  await button("Engenharia").click();
  await openSheet(page, "Produto", "KIT-" + suffix, "Kit das tiras " + suffix);
  await page.getByText("Planejamento por ciclo", { exact: true }).click();
  await field("Quantidade de unidades").fill("3");
  const load = page.getByRole("table", { name: step + " · carga por ciclo da ficha publicada" });
  const strip = "Tiras Laterais " + suffix + " Tempo";
  await expect(load.locator("tbody td")).toHaveText([strip, "1.700", "45", "3", "1", "0,0265", "45"]);

  await button("Ordens de produção").click();
  await page.getByRole("button", { name: new RegExp(number + "\\b") }).click();
  const materials = page.getByRole("region", { name: "Materiais da ordem" });
  await materials.getByRole("button", { name: "Ver conta de Placa crua " + suffix, exact: true }).click();
  await expect(materials.getByText("Necessário arredondado: sai de 2 em 2 PL.", { exact: true })).toBeVisible();
});
