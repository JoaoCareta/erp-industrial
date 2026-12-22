import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { addCatalogItem, countingUnit, loginToFactory, openSheet, publishSheet, stepSectors } from "./catalog";

/**
 * Composição, 4.5: republicada a ficha do Chalé, a tela dele lista a Vila, cuja V1 congela a ficha V1 da peça. "Publicar nova
 * versão" publica a V2 da Vila com a ficha de hoje, e o Chalé deixa de listá-la.
 */
test("a ficha republicada da peça lista o produto desatualizado e publica a nova versão dele", async ({ page }) => {
  const authorization = await loginToFactory(page);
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
  await stepSectors(page.request, authorization, ["Corte " + suffix]);
  const partSheet = (perPiece: number) => ({
    inputs: [{ materialId: board, unitId: plate, perPiece }],
    steps: ["Corte " + suffix],
  });
  await publishSheet(page.request, authorization, "/parts/" + chalet, partSheet(0.1));
  await publishSheet(page.request, authorization, "/products/" + village, {
    pieces: [{ partId: chalet, quantity: 2 }],
    materials: [],
  });
  await publishSheet(page.request, authorization, "/parts/" + chalet, partSheet(0.2));

  await page.getByRole("button", { name: "Engenharia", exact: true }).click();
  await openSheet(page, "Peça", "CHA-" + suffix, "Chalé " + suffix);
  const outdated = page.getByRole("region", { name: "Produtos desatualizados" });
  const row = outdated.getByRole("row").filter({ hasText: "Vila Natalina " + suffix });
  // A última versão do produto e a ficha da peça que ela usa.
  await expect(row.getByRole("cell")).toHaveText(["Vila Natalina " + suffix, "V1", "V1", "Publicar nova versão"]);
  await row.getByRole("button", { name: "Publicar nova versão", exact: true }).click();
  await expect(outdated).toBeHidden();
  const versions = await page.request.get("/api/units/eduk/products/" + village + "/versions", {
    headers: { authorization },
  });
  expect(await versions.json()).toEqual([1, 2]);
});
