import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { addCatalogItem, countingUnit, finishRouting, loginToFactory, openBalance } from "./catalog";

test("58 placas aprovadas abastecem outra OS e recebem custo final de cinco reais", async ({ page }) => {
  test.slow();
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const plant = "/api/units/eduk";
  const prefix = "INT-" + randomUUID().slice(0, 8);
  const producerName = "Placas internas " + prefix;
  const item = (kind: string, suffix: string, name: string, extra: Record<string, unknown> = {}) =>
    addCatalogItem(page.request, authorization, kind, { code: prefix + "-" + suffix, name, ...extra });
  const unitId = await countingUnit(page.request, authorization, "PL", "Placa");
  const categoryId = await item("category", "CAT", "Madeira");
  const dataUrl = await page.evaluate(() => {
    const canvas = document.createElement("canvas");
    canvas.width = 2;
    canvas.height = 1;
    const context = canvas.getContext("2d");
    if (context === null) throw new Error("canvas sem contexto 2d");
    context.fillStyle = "white";
    context.fillRect(0, 0, 2, 1);
    return canvas.toDataURL("image/png");
  });
  const materialId = await item("material", "MAT", "Placa intermediária " + prefix, {
    unitId,
    categoryId,
    photo: { dataUrl },
  });
  const partId = await item("part", "PAR", "Peça " + prefix);
  const producer = await item("product", "PRO", producerName);
  const consumer = await item("product", "CON", "Kit consumidor " + prefix);
  const pieces = [{ partId, quantity: 1, steps: ["Corte"] }];
  async function publish(product: string, materials: object[], output?: object) {
    const drafts = plant + "/products/" + product + "/drafts";
    const result = await page.request.post(drafts, { headers, data: { pieces, materials, output } });
    expect(result.ok()).toBe(true);
    const draft = await result.json();
    expect(
      (await page.request.post(drafts + "/" + draft.id + "/publication", { headers, data: { revision: 1 } })).ok(),
    ).toBe(true);
  }
  // Composição, 6.4: o editor não tem mais destino da produção; a ficha antiga com destino vem pela API e segue produzindo.
  await publish(producer, [], { materialId, unitId });
  await publish(consumer, [{ materialId, unitId, quantity: 1 }]);
  const button = (name: string) => page.getByRole("button", { name, exact: true });
  const orders = plant + "/production-orders";
  async function release(product: string, version: number, quantity: number) {
    const path = orders + "/" + randomUUID();
    expect((await page.request.put(path, { headers, data: { productId: product, version, quantity } })).ok()).toBe(
      true,
    );
    expect((await page.request.put(path + "/release", { headers })).ok()).toBe(true);
    return path;
  }
  const path = await release(producer, 1, 100);
  await finishRouting(page.request, authorization, path);
  await page.setViewportSize({ width: 768, height: 1024 });
  await page.getByRole("button", { name: /^Menu · / }).click();
  await button("Ordens de produção").click();
  await page.getByRole("button", { name: new RegExp(producerName) }).click();
  await page.getByLabel("Custo provisório por unidade (R$)").fill("4");
  await page.getByLabel("Origem da estimativa").fill("Ensaio sintético de corte");
  await button("Registrar estimativa").click();
  await expect(page.getByText("Ensaio sintético de corte", { exact: true })).toBeVisible();
  await page.getByLabel("Unidades aprovadas").fill("58");
  await page.getByLabel("Unidades com avaria").fill("2");
  await button("Confirmar conferência").click();
  await expect(page.getByText("R$ 232,00", { exact: true }).first()).toBeVisible();
  const consuming = await release(consumer, 1, 20);
  expect(
    (
      await page.request.put(consuming + "/reports/" + randomUUID(), {
        headers,
        data: {
          pieceIndex: 0,
          stepIndex: 0,
          quantity: 1,
          consumption: { materialId, quantity: "10" },
          minutes: 30,
        },
      })
    ).ok(),
  ).toBe(true);
  await page.getByLabel("Unidades aprovadas").fill("2");
  await button("Confirmar conferência").click();
  await expect(page.getByText("R$ 240,00", { exact: true }).first()).toBeVisible();
  await button("Encerrar OS").click();
  await page.getByLabel("Motivo do encerramento").fill("Fim do ensaio");
  await page.getByLabel("Custo total apurado (R$)").fill("300");
  await button("Confirmar encerramento").click();
  await expect(page.getByRole("heading", { name: "OS encerrada" })).toBeVisible();
  await expect(page.getByText("R$ 250,00", { exact: true })).toBeVisible();
  await page.getByText("Custos dos consumos vinculados").click();
  const linked = page.getByRole("table", { name: "Custos dos consumos vinculados" });
  await expect(linked.getByRole("row", { name: /10 PL R\$\s50,00 R\$\s10,00/ })).toBeVisible();
  await page.setViewportSize({ width: 320, height: 740 });
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320);
  const replay = await page.request.put(path + "/closure", {
    headers,
    data: { reason: "Fim do ensaio", totalCost: "300.00" },
  });
  expect(replay.ok()).toBe(true);
  await page.getByRole("button", { name: /^Menu · / }).click();
  await button("Estoque").click();
  await page.getByRole("tab", { name: "Produtos intermediários", exact: true }).click();
  await openBalance(page, materialId);
  const photo = page.getByRole("img", { name: "Foto de Placa intermediária " + prefix });
  // O servidor grava a foto codificada de novo; o formato e o tamanho se mantêm.
  await expect(photo).toHaveAttribute("src", /^data:image\/png;base64,/);
  await expect.poll(() => photo.evaluate((image) => (image as HTMLImageElement).naturalWidth)).toBe(2);
  await expect(page.getByRole("region", { name: "Usado em" })).toContainText("Produto · ");
  await expect(page.getByRole("region", { name: "Usado em" })).toContainText("Kit consumidor " + prefix);
  const rows = page.getByRole("row").filter({ hasText: "Produção interna" });
  await expect(rows).toHaveCount(2);
  // Dia na fábrica, A1-45: a OS pelo número, sem a conferência pelo identificador interno.
  await expect(rows.first()).toContainText(/Produção interna · OS-\d{4}/);
  await expect(rows.first()).not.toContainText("Conferência");
  await expect(page.getByRole("row").filter({ hasText: "Consumo da produção" })).toContainText("-10 PL");
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320);
  await page.getByRole("tab", { name: "Produtos", exact: true }).click();
  await openBalance(page, consumer);
  await expect(page.getByRole("heading", { name: "Kit consumidor " + prefix })).toBeVisible();
  await expect(page.getByRole("region", { name: "Produtos intermediários utilizados" })).toContainText(
    "Placa intermediária " + prefix,
  );
  await expect(page.getByText("Registrar entrada", { exact: true })).toHaveCount(0);
});
