import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { addCatalogItem, loginToFactory } from "./catalog";

test("a Gestão abre os lançamentos da expedição e do estorno que somam R$ 320", async ({ page }) => {
  test.slow();
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const suffix = randomUUID().slice(0, 8);
  const name = "Kit comercial " + suffix;
  const productId = await addCatalogItem(page.request, authorization, "product", { code: "COM-" + suffix, name });
  const sales = "/api/units/eduk/sales";
  const channelId = randomUUID();
  await expect(
    await page.request.patch("/api/units/eduk/costs/channels/" + channelId, {
      headers,
      data: { name: "Loja " + suffix, active: true },
    }),
  ).toBeOK();
  await expect(
    await page.request.put(sales + "/products/" + productId + "/opening/" + randomUUID(), {
      headers,
      data: { quantity: 30 },
    }),
  ).toBeOK();
  await page.getByRole("button", { name: "Vendas", exact: true }).click();
  await page.getByLabel("Produto", { exact: true }).selectOption(productId);
  await page.getByLabel("Data", { exact: true }).fill("2026-11-23");
  await page.getByLabel("Canal", { exact: true }).selectOption(channelId);
  await page.getByLabel("Quantidade", { exact: true }).fill("10");
  await page.getByLabel("Preço unitário (R$)").fill("40");
  await page.getByRole("button", { name: "Registrar venda", exact: true }).click();
  // No histórico, a data de cada linha abre a venda.
  const opener = ["Abrir venda de 23/11/2026", name, "Loja " + suffix].join(", ");
  await page.getByRole("button", { name: opener, exact: true }).click();
  const detail = page.getByRole("region", { name: "Venda selecionada" });
  await expect(detail.getByRole("heading")).toContainText("Confirmada");
  await detail.getByLabel("Data da expedição").fill("2026-11-24");
  await detail.getByLabel("Unidades a expedir").fill("10");
  await detail.getByRole("button", { name: "Registrar expedição" }).click();
  await expect(detail.getByRole("heading")).toContainText("Expedida");
  await detail.getByText("Estorno comercial", { exact: true }).click();
  await detail.getByLabel("Data do estorno").fill("2026-11-26");
  await detail.getByLabel("Unidades estornadas").fill("2");
  await detail.getByLabel("Motivo do estorno").fill("Estorno de dois kits");
  await detail.getByRole("button", { name: "Reconhecer estorno" }).click();
  await expect(detail.getByText(/2 estornadas/)).toBeVisible();
  await page.getByRole("button", { name: "Painel do turno", exact: true }).click();
  await page.getByLabel("Início do período").fill("2026-11-24");
  await page.getByLabel("Fim do período").fill("2026-11-26");
  const management = page.getByRole("region", { name: "Valor das vendas expedidas" });
  await management.getByText(/Total líquido/).click();
  const rows = management.getByRole("listitem").filter({ hasText: name });
  await expect(rows).toHaveCount(2);
  await expect(rows.filter({ hasText: "24/11/2026" })).toContainText("R$ 400,00");
  await expect(rows.filter({ hasText: "26/11/2026" })).toContainText("-R$ 80,00");
  await rows.filter({ hasText: "Estorno comercial" }).getByRole("button").click();
  await expect(detail.getByRole("heading")).toHaveText(name + " · Expedida");
});
