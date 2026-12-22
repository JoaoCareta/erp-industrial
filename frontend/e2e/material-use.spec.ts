import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { loginToFactory } from "./catalog";
import { plant, prepareVillage } from "./village";

/**
 * Composição, Fase 7: a baixa automática do material no apontamento. A Vila por peça leva a Casinha Branca no corte, 49 por
 * placa e 2 placas por corte: 98 Casinhas cortadas baixam sozinhas 2 placas brancas, sem o operador informar o consumo; o
 * real informado de 1,5 placa deixa meia placa de sobra, a OS mostra a baixa automática e o ajuste em separado, e a caixa
 * sai no Checklist.
 */
test("98 casinhas cortadas baixam sozinhas um corte de 2 placas e a sobra sai a menos", async ({ page }) => {
  test.slow(); // Publish one part sheet per piece and open stock for each material before exercising the UI.
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const { productId, stock } = await prepareVillage(page.request, authorization, true);
  const orderPath = plant + "/production-orders/" + randomUUID();
  const created = await page.request.put(orderPath, { headers, data: { productId, version: 1, quantity: 100 } });
  expect(created.ok(), await created.text()).toBe(true);
  const release = await page.request.put(orderPath + "/release", { headers });
  expect(release.ok(), await release.text()).toBe(true);
  const number = "OS-" + String((await release.json()).number).padStart(4, "0");
  const button = (name: string) => page.getByRole("button", { name, exact: true });
  const white = async () => (await page.request.get(stock[0].path, { headers })).json();
  const before = await white();

  await button("Kanban").click();
  await page
    .getByRole("region", { name: "Corte Laser", exact: true })
    .getByRole("button", { name: number + " · Casinha Branca · Corte Laser", exact: true })
    .click();
  await page.getByLabel("Peças concluídas", { exact: true }).fill("98");
  // Economia: a tela traz o previsto da placa; o operador informa o real, meia placa a menos que as 2 do corte.
  await page.getByLabel("Consumo real de Placa MDF 2,5mm UF Branca", { exact: true }).fill("1,5");
  // Sem Iniciar etapa, o apontamento pede quanto tempo levou.
  await page.getByLabel("min", { exact: true }).fill("40");
  await button("Registrar apontamento").click();
  await expect(page.getByText("Apontamento registrado.", { exact: true })).toBeVisible();

  const after = await white();
  expect(Number(after.physical)).toBe(Number(before.physical) - 1.5);
  expect(Number(after.reserved)).toBe(Number(before.reserved) - 1.5);
  const execution = await page.request.get(orderPath + "/execution", { headers });
  const plate = (await execution.json()).materials.find(
    (m: { materialId: string }) => m.materialId === stock[0].materialId,
  );
  expect(plate).toMatchObject({ automatic: "2", adjusted: "-0.5", consumed: "1.5" });

  await button("Voltar ao Kanban").click();
  await button("Ordens de produção").click();
  await page.getByRole("button", { name: new RegExp(number + "\\b") }).click();
  const materials = page.getByRole("region", { name: "Materiais da ordem" });
  await materials.getByRole("button", { name: "Ver conta de Placa MDF 2,5mm UF Branca", exact: true }).click();
  await expect(materials.getByText("Baixa automática", { exact: true })).toBeVisible();
  await expect(materials.getByText("-0,5 PL", { exact: true })).toBeVisible();

  // Correção 1 da Fase 7: a caixa sai sozinha. Na Vila por peça ela é insumo da montagem final, no Checklist: 10 conferidos, 10 CX.
  const box = stock.find((material) => material.opening === "150");
  const boxes = async () => (await page.request.get(String(box?.path), { headers })).json();
  const boxBefore = await boxes();
  await button("Kanban").click();
  await page
    .getByRole("region", { name: "Checklist", exact: true })
    .getByRole("button", { name: number + " · [MONTAGEM FINAL] · Checklist", exact: true })
    .click();
  await page.getByLabel("Peças concluídas", { exact: true }).fill("10");
  await page.getByLabel("min", { exact: true }).fill("20");
  await button("Registrar apontamento").click();
  await expect(page.getByText("Apontamento registrado.", { exact: true })).toBeVisible();
  expect(Number((await boxes()).physical)).toBe(Number(boxBefore.physical) - 10);
});
