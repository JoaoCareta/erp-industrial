import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { addCatalogItem, countingUnit, loginToFactory } from "./catalog";

test("a reserva e a entrada em outro posto atualizam os materiais no painel aberto", async ({ page, browser }) => {
  test.slow();
  await loginToFactory(page);
  const second = await browser.newContext({ baseURL: process.env.WEB_ORIGIN || "http://localhost:18081" });
  try {
    const writer = await second.newPage();
    const authorization = await loginToFactory(writer);
    const headers = { authorization };
    const plant = "/api/units/eduk";
    const uid = randomUUID().slice(0, 8);
    const item = (kind: string, code: string, name: string, links: Record<string, string> = {}) =>
      addCatalogItem(writer.request, authorization, kind, { code: code + uid, name, ...links });
    const unitId = await countingUnit(writer.request, authorization, "PL", "Placa");
    const categoryId = await item("category", "MD", "Madeira " + uid);
    const name = "Placa de acompanhamento " + uid;
    const materialId = await item("material", "PL", name, { categoryId, unitId });
    const productId = await item("product", "KT", "Kit " + uid);
    const partId = await item("part", "PC", "Base " + uid);
    const material = plant + "/stock/materials/" + materialId;
    const put = async (path: string, data?: unknown) =>
      expect(await second.request.put(path, { headers, data })).toBeOK();
    await put(material + "/opening/" + randomUUID(), { unitId, quantity: "60" });
    const drafts = plant + "/products/" + productId + "/drafts";
    const draft = await writer.request.post(drafts, {
      headers,
      data: { pieces: [{ partId, quantity: 1, steps: ["Corte"] }], materials: [{ materialId, unitId, quantity: "1" }] },
    });
    await expect(draft).toBeOK();
    await expect(
      await writer.request.post(drafts + "/" + (await draft.json()).id + "/publication", {
        headers,
        data: { revision: 1 },
      }),
    ).toBeOK();
    const order = async (quantity: number) => {
      const path = plant + "/production-orders/" + randomUUID();
      await put(path, { productId, version: 1, quantity });
      return path;
    };
    const first = await order(25);
    await put(first + "/release");
    await put(first + "/reports/" + randomUUID(), {
      pieceIndex: 0,
      stepIndex: 0,
      quantity: 25,
      consumption: { materialId, quantity: "25" },
      minutes: 30,
    });
    const upcoming = await order(20);
    await writer.close();
    await page.bringToFront();
    await expect(await second.request.get(plant + "/dashboard/changes", { headers, timeout: 6000 })).toBeOK();
    const observing = page.waitForRequest((r) => r.url().includes("/dashboard/changes?after="), { timeout: 15_000 });
    await page.getByRole("button", { name: "Painel do turno", exact: true }).click();
    await observing;
    // Os 25 usados põem o material na quinzena, entre os em dia; o livre muda com a reserva e a entrada do outro posto.
    const materials = page
      .getByRole("region", { name: "Tendência e sugestão da quinzena" })
      .getByRole("region", { name: "Matéria-prima" });
    const row = materials.getByRole("row").filter({ hasText: name });
    await materials.getByText(/^Ver \d+ em dia$/).click();
    const free = (text: string) => row.getByRole("cell", { name: text, exact: true });
    await expect(free("35,00 PL")).toBeVisible();
    await put(upcoming + "/release");
    await expect(free("15,00 PL")).toBeVisible({ timeout: 6000 });
    await put(material + "/receipts/" + randomUUID(), { unitId, quantity: "20" });
    await expect(free("35,00 PL")).toBeVisible({ timeout: 6000 });
  } finally {
    await second.close();
  }
});
