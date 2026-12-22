import { randomUUID } from "node:crypto";
import { expect, test } from "@playwright/test";
import { addCatalogItem, loginToFactory } from "./catalog";

test("salva a comissão na própria linha e leva o preço negociado ao rascunho da venda", async ({ page }) => {
  test.slow();
  const headers = { authorization: await loginToFactory(page) };
  const api = page.request;
  const unit = "/api/units/eduk";
  const channelId = randomUUID();
  const suffix = channelId.slice(0, 8);
  const productId = await addCatalogItem(api, headers.authorization, "product", {
    code: "PR-" + suffix,
    name: "Produto " + suffix,
  });
  const partId = await addCatalogItem(api, headers.authorization, "part", {
    code: "PC-" + suffix,
    name: "Peça " + suffix,
  });
  const drafts = unit + "/products/" + productId + "/drafts";
  const draft = await api.post(drafts, {
    headers,
    data: { pieces: [{ partId, quantity: 1, steps: ["Montagem"] }], materials: [] },
  });
  expect(draft.status()).toBe(200);
  const publication = await api.post(drafts + "/" + (await draft.json()).id + "/publication", {
    headers,
    data: { revision: 1 },
  });
  expect(publication.status()).toBe(200);
  const channelPath = unit + "/costs/channels/" + channelId;
  expect((await api.patch(channelPath, { headers, data: { name: "Canal " + suffix, active: true } })).status()).toBe(
    200,
  );
  const listing = unit + "/costs/products/" + productId + "/channels/" + channelId;
  expect((await api.patch(listing, { headers, data: { ref: 6000 } })).status()).toBe(200);

  await page.getByRole("button", { name: "Custos e preços", exact: true }).click();
  await page.getByLabel("Produto e versão").selectOption(productId + "|1");
  await page.getByLabel("R$/hora em Montagem").fill("0");
  await page.getByLabel("Serviço externo por unidade (R$)").fill("6.16");
  await page.getByRole("button", { name: "Calcular custo" }).click();
  await expect(page.locator(".quote-memory .price-result")).toHaveText("R$ 6,16");
  await page.getByRole("tab", { name: "Preços por canal", exact: true }).click();
  await page.getByLabel("Canal de venda").selectOption(channelId);
  await page.getByLabel("Preço final (R$)").fill("53");
  await page.getByText("Composição das taxas", { exact: true }).click();

  const trigger = page.getByRole("button", { name: "Editar Comissão", exact: true });
  await trigger.click();
  const commission = page.getByRole("form", { name: "Editar Comissão", exact: true });
  await expect(commission.getByLabel("Comissão (%)")).toBeFocused();
  expect(
    await trigger.evaluate(
      (button) => button.closest(".price-row")?.nextElementSibling?.id === button.getAttribute("aria-controls"),
    ),
  ).toBe(true);
  await commission.getByLabel("Comissão (%)").fill("10");
  await commission.getByRole("button", { name: "Salvar" }).click();
  await expect(commission).toBeHidden();
  const stored = await api.get(unit + "/costs/channels", { headers, params: { productId } });
  expect(stored.status()).toBe(200);
  type Channel = { id: string; ref: number | null; rates: Record<string, number | null> };
  expect(((await stored.json()) as Channel[]).find((c) => c.id === channelId)).toMatchObject({
    ref: 6000,
    rates: { commission: 1000, payment: null, tax: null, fixed: null },
  });

  await page.getByRole("button", { name: "Editar Taxas e imposto", exact: true }).click();
  const rates = page.getByRole("form", { name: "Editar Taxas e imposto" });
  await rates.getByLabel("Taxa fixa (R$)").fill("2");
  await rates.getByLabel("Meio de pagamento (%)").fill("3");
  await rates.getByLabel("Imposto (%)").fill("5");
  await rates.getByRole("button", { name: "Salvar" }).click();
  const summary = page.getByRole("region", { name: "Resumo por unidade" });
  await expect(summary.getByText("R$ 11,54", { exact: true })).toBeVisible();
  await expect(summary.getByText("R$ 35,30", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "Usar nesta venda" }).click();
  const sale = page.getByRole("group", { name: "Registrar venda" });
  await expect(sale.getByLabel("Produto", { exact: true })).toHaveValue(productId);
  await expect(sale.getByLabel("Canal", { exact: true })).toHaveValue(channelId);
  await expect(sale.getByLabel("Preço unitário (R$)")).toHaveValue("53,00");
});
