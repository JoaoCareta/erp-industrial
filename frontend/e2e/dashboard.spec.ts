import { randomUUID } from "node:crypto";
import { resolve } from "node:path";
import { expect, test } from "@playwright/test";
import { addCatalogItem, countingUnit, loginToFactory, negativeMaterial, stepSectors } from "./catalog";

test("o painel abre o extrato das 20 placas livres e o Kanban das quatro peças disponíveis", async ({ page }) => {
  test.slow();
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const nonce = randomUUID().slice(0, 8);
  const unit = "/api/units/eduk";
  const materialName = "Placa de reposição " + nonce;
  const step = "Corte de placas " + nonce;
  const item = (kind: string, name: string, extra: Record<string, string> = {}) =>
    addCatalogItem(page.request, authorization, kind, {
      code: kind + "-" + nonce,
      name,
      ...extra,
    });
  const unitId = await countingUnit(page.request, authorization, "PL", "Placa");
  const categoryId = await item("category", "Madeira " + nonce);
  const materialId = await item("material", materialName, { categoryId, unitId });
  const productId = await item("product", "Kit de reposição " + nonce);
  const partId = await item("part", "Casinha " + nonce);
  await stepSectors(page.request, authorization, [step, "#finished"]);
  const draftPath = unit + "/products/" + productId + "/drafts";
  const draft = await page.request.post(draftPath, {
    headers,
    data: {
      pieces: [{ partId, quantity: 1, steps: [step, "#finished"] }],
      materials: [{ materialId, unitId, quantity: "5.5" }],
    },
  });
  await expect(draft).toBeOK();
  await expect(
    await page.request.post(draftPath + "/" + (await draft.json()).id + "/publication", {
      headers,
      data: { revision: 1 },
    }),
  ).toBeOK();
  const ledger = unit + "/stock/materials/" + materialId;
  const put = async (path: string, data?: object) => expect(await page.request.put(path, { headers, data })).toBeOK();
  await put(ledger + "/opening/" + randomUUID(), { quantity: "75", unitId });
  const orderId = randomUUID();
  const order = unit + "/production-orders/" + orderId;
  await put(order, { productId, version: 1, quantity: 10 });
  await put(order + "/release");
  await put(order + "/reports/" + randomUUID(), {
    pieceIndex: 0,
    stepIndex: 0,
    quantity: 6,
    consumption: { materialId, quantity: "25" },
    minutes: 30,
  });
  await put(order + "/reports/" + randomUUID(), { pieceIndex: 0, stepIndex: 1, quantity: 2, minutes: 30 });
  const panel = page.getByRole("button", { name: "Painel do turno", exact: true });
  await panel.click();
  // A quinzena guarda o material usado nos 15 dias em "Ver N em dia": livre 20 (75 − 25 usados − 30 ainda reservados).
  const materials = page
    .getByRole("region", { name: "Tendência e sugestão da quinzena" })
    .getByRole("region", { name: "Matéria-prima" });
  const row = materials.getByRole("row").filter({ hasText: materialName });
  const showUpToDate = () => materials.getByText(/^Ver \d+ em dia$/).click();
  await expect(materials.getByText(/^Ver \d+ em dia$/)).toBeVisible();
  await expect(row).toHaveCount(0);
  await showUpToDate();
  for (const width of [320, 768, 1024]) {
    await page.setViewportSize({ width, height: 830 });
    // No cartão do celular, a célula leva o rótulo da coluna antes do número.
    await expect(row.getByRole("cell", { name: /^(Livre )?20,00 PL$/ })).toBeVisible();
    await expect(row).toContainText("Em dia");
    await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    await page.screenshot({ path: resolve("../reports/painel-fabrica-" + width + ".png"), animations: "disabled" });
  }
  await row.getByRole("button").click();
  await expect(page.getByRole("heading", { name: materialName, exact: true })).toBeVisible();
  await expect(page.getByRole("heading", { name: "Extrato de movimentos", exact: true })).toBeVisible();
  await panel.click();
  const lane = page.getByRole("region", { name: "Produção por etapa" }).getByRole("row").filter({ hasText: step });
  await expect(lane.getByRole("cell", { name: "4", exact: true })).toBeVisible();
  await lane.getByRole("button", { name: step }).click();
  await expect(page.getByLabel("Filtrar por etapa")).toHaveValue(step);
  await page.getByRole("button", { name: new RegExp("Casinha " + nonce) }).click();
  await expect(page.getByText("Casinha " + nonce, { exact: true }).first()).toBeVisible();
  await test.step("Etapa chamada #finished e peças concluídas abrem colunas distintas", async () => {
    const stages = page.getByRole("region", { name: "Produção por etapa" });
    const board = page.getByRole("group", { name: "Etapas do roteiro" });
    for (const [button, lane, quantity] of [
      ["#finished", "#finished", "4 disponíveis"],
      ["Concluídas", "Concluído", "2 concluídas"],
    ]) {
      await panel.click();
      await stages.getByRole("button", { name: button, exact: true }).click();
      await expect(board.getByRole("region")).toHaveCount(1);
      const card = board
        .getByRole("region", { name: lane, exact: true })
        .getByRole("button", { name: new RegExp("Casinha " + nonce) });
      await expect(card).toContainText(quantity);
    }
  });
  await panel.click();
  await showUpToDate();
  await expect(row).toBeVisible();
  await put(ledger + "/receipts/" + randomUUID(), { quantity: "10", unitId });
  // A entrada de 10 chega ao Painel sem recarregar: o livre passa de 20 para 30, e o material segue na área pelo uso da quinzena.
  await expect(row.getByRole("cell", { name: /^(Livre )?30,00 PL$/ })).toBeVisible({ timeout: 10_000 });
});

test("o consumo além da reserva e do livre abre o alerta de estoque negativo, e a entrada o fecha", async ({
  page,
}) => {
  const authorization = await loginToFactory(page);
  const { unitId, name, ledger, number } = await negativeMaterial(page.request, authorization);
  const headers = { authorization };
  const balance = await (await page.request.get(ledger, { headers })).json();
  expect(balance).toMatchObject({ physical: "-2", reserved: "0", available: "-2" });
  const panel = page.getByRole("button", { name: "Painel do turno", exact: true });
  await panel.click();
  const row = page.getByRole("region", { name: "Estoque negativo" }).getByRole("row").filter({ hasText: name });
  await expect(row.getByRole("cell", { name: number, exact: true })).toBeVisible();
  await expect(row.getByRole("cell", { name: "2 PL", exact: true })).toBeVisible();
  await row.getByRole("button", { name, exact: true }).click();
  await expect(page.getByRole("heading", { name, exact: true })).toBeVisible();
  await expect(page.getByRole("alert").filter({ hasText: "Estoque negativo" })).toBeVisible();
  await panel.click();
  await expect(row).toBeVisible();
  // A entrada que volta o livre a zero fecha o alerta sozinha.
  const receipt = await page.request.put(ledger + "/receipts/" + randomUUID(), {
    headers,
    data: { quantity: "2", unitId },
  });
  await expect(receipt).toBeOK();
  await expect(row).toHaveCount(0, { timeout: 10_000 });
});
