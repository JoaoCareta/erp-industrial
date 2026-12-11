import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { addCatalogItem, countingUnit, loginToFactory } from "./catalog";
import { checkNotNull } from "../tests/support/checkNotNull";

// Aberto, o "Alterar preço" desliza 4 px por 180 ms: medir campo e botão no meio disso compara posições de quadros diferentes.
test.use({ contextOptions: { reducedMotion: "reduce" } });

test("o preço digitado em Compras vale até uma compra no mesmo dia ou depois", async ({ page }) => {
  const authorization = await loginToFactory(page);
  const suffix = randomUUID().slice(0, 8);
  const categoryId = await addCatalogItem(page.request, authorization, "category", {
    code: "MAD-" + suffix,
    name: "Madeira",
  });
  const unitId = await countingUnit(page.request, authorization, "PL", "Placa");
  const name = "Placa de MDF " + suffix;
  const materialId = await addCatalogItem(page.request, authorization, "material", {
    code: "MDF-" + suffix,
    name,
    categoryId,
    unitId,
  });

  await page.getByRole("button", { name: "Compras", exact: true }).click();
  const material = page.getByRole("combobox", { name: "Material", exact: true });
  await material.selectOption(materialId);
  await expect(page.getByText("Preço em uso: sem preço", { exact: true })).toBeVisible();
  await page.getByText("Alterar preço", { exact: true }).click();
  const field = page.getByLabel("Preço por unidade (R$ por PL)", { exact: true });
  const save = page.getByRole("button", { name: "Salvar preço", exact: true });
  // O botão fica ao lado do campo, com a base alinhada à dele.
  const [input, button] = [
    checkNotNull(await field.boundingBox(), "campo"),
    checkNotNull(await save.boundingBox(), "botão"),
  ];
  expect(button.x).toBeGreaterThan(input.x + input.width);
  expect(Math.abs(button.y + button.height - input.y - input.height)).toBeLessThanOrEqual(1);
  await field.fill("35,90");
  await save.click();
  await expect(page.getByText("Preço salvo.", { exact: true })).toBeVisible();
  const typed = page.getByText(/^Preço em uso: R\$\s35,90 por PL · digitado em \d{2}\/\d{2}\/\d{4}$/);
  await expect(typed).toBeVisible();

  // Uma compra no dia em que o preço foi digitado vence o digitado.
  const [day, month, year] = checkNotNull((await typed.textContent())?.slice(-10), "data do preço").split("/");
  const purchase = await page.request.put("/api/units/eduk/purchases/" + randomUUID(), {
    headers: { authorization },
    data: {
      materialId,
      unitId,
      quantity: "10",
      amount: "125",
      date: [year, month, day].join("-"),
      supplier: "Madeireira",
    },
  });
  expect(purchase.ok(), await purchase.text()).toBe(true);
  await page.reload();
  await page.getByRole("button", { name: "Compras", exact: true }).click();
  await material.selectOption(materialId);
  await expect(
    page.getByText("Preço em uso: R$ 12,50 por PL · compra de " + [day, month, year].join("/"), { exact: true }),
  ).toBeVisible();

  const summary = await page.request.get("/api/units/eduk/purchases/summary?materialId=" + materialId, {
    headers: { authorization },
  });
  expect((await summary.json()).priceInUse).toMatchObject({ unitPrice: "12.50", source: "purchase" });
});
