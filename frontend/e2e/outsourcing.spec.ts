import { randomUUID } from "node:crypto";
import { expect, test, type APIRequestContext, type Page } from "@playwright/test";
import { addCatalogItem, loginToFactory } from "./catalog";

const unit = "/api/units/eduk";
const partialDate = "2026-11-27";
const completionDate = "2026-11-30";

async function releaseKitOrder(request: APIRequestContext, authorization: string) {
  const headers = { authorization };
  const suffix = randomUUID().slice(0, 8);
  const productId = await addCatalogItem(request, authorization, "product", {
    code: "KIT-" + suffix,
    name: "Kit de montagem " + suffix,
  });
  const partId = await addCatalogItem(request, authorization, "part", {
    code: "BASE-" + suffix,
    name: "Base do kit " + suffix,
  });
  const drafts = unit + "/products/" + productId + "/drafts";
  const draft = await request.post(drafts, {
    headers,
    data: { pieces: [{ partId, quantity: 1, steps: ["Montagem"] }], materials: [] },
  });
  expect(draft.status(), "create the kit draft").toBe(200);
  const publish = await request.post(drafts + "/" + (await draft.json()).id + "/publication", {
    headers,
    data: { revision: 1 },
  });
  expect(publish.status(), "publish the kit sheet").toBe(200);
  const orderId = randomUUID();
  const order = unit + "/production-orders/" + orderId;
  expect((await request.put(order, { headers, data: { productId, version: 1, quantity: 100 } })).status()).toBe(200);
  expect((await request.put(order + "/release", { headers })).status()).toBe(200);
  return orderId;
}

async function fillDelivery(page: Page, date: string, returned: number, lost: number, note: string) {
  if (!(await page.getByLabel("Data do retorno", { exact: true }).isVisible())) {
    await page.getByText(/^Registrar retorno ou perda · /).click();
  }
  await page.getByLabel("Data do retorno", { exact: true }).fill(date);
  await page.getByLabel("Devolvidas", { exact: true }).fill(String(returned));
  await page.getByLabel("Perda confirmada", { exact: true }).fill(String(lost));
  await page.getByLabel("Observação", { exact: true }).fill(note);
}

test("lote de 100 kits mantém cinco a entregar e libera R$ 200 uma única vez", async ({ page }) => {
  test.slow();
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const orderId = await releaseKitOrder(page.request, authorization);
  const partner = "Montagem " + randomUUID().slice(0, 8);
  await page.getByRole("button", { name: "Terceiros", exact: true }).click();
  await page.getByRole("button", { name: "Nova remessa", exact: true }).click();
  await page.getByLabel("OS e serviço").selectOption(orderId + "|kit");
  await page.getByRole("combobox", { name: "Terceiro", exact: true }).fill(partner);
  await page.getByLabel("Data de envio").fill("2026-11-26");
  await page.getByLabel("Quantidade enviada").fill("100");
  await page.getByLabel("Valor unitário do serviço").fill("2.00");
  const created = page.waitForResponse(
    (r) => r.request().method() === "PUT" && new URL(r.url()).pathname.startsWith(unit + "/outsourcing/"),
  );
  await page.getByRole("button", { name: "Registrar remessa", exact: true }).click();
  const response = await created;
  expect(response.status()).toBe(200);
  const { id: shipmentId } = await response.json();
  const shipment = unit + "/outsourcing/" + shipmentId;
  const period = async (date: string) => {
    const response = await page.request.get(unit + "/dashboard/management/outsourcing", {
      headers,
      params: { from: date, until: date },
    });
    expect(response.status(), "read management entries for " + date).toBe(200);
    const report: { total: string; entries: { sourceId: string; amount: string; date: string }[] } =
      await response.json();
    return { total: Number(report.total), entries: report.entries.filter((row) => row.sourceId === shipmentId) };
  };
  const beforePartial = await period(partialDate);
  const beforeCompletion = await period(completionDate);
  expect(beforePartial.entries).toHaveLength(0);
  expect(beforeCompletion.entries).toHaveLength(0);

  const lot = page.getByRole("article").filter({ hasText: partner });
  await expect(lot.getByText("0% concluído")).toBeVisible();
  const entries = shipment + "/returns/";
  const submit = page.getByRole("button", { name: "Registrar retorno ou perda", exact: true });
  for (const [returned, lost, note] of [
    [60, 0, "Primeira entrega"],
    [35, 5, "Segunda entrega e avarias"],
  ] as const) {
    await fillDelivery(page, partialDate, returned, lost, note);
    const saved = page.waitForResponse(
      (r) => r.request().method() === "PUT" && new URL(r.url()).pathname.startsWith(entries),
    );
    await submit.click();
    expect((await saved).status()).toBe(200);
    await expect(page.getByText(new RegExp(note))).toBeVisible();
  }
  await expect(lot.getByText("95% concluído")).toBeVisible();
  await expect(lot.getByText("A entregar", { exact: true }).locator("..")).toContainText("5 produtos");
  await expect(lot.getByText("A liberação aguarda a conclusão do lote.")).toBeVisible();
  // A lista abre com os lotes em aberto e diz, sem abrir o lote, o que falta voltar.
  const listed = page
    .getByRole("navigation", { name: "Lotes de terceiros" })
    .getByRole("button")
    .filter({ hasText: partner });
  await expect(listed).toContainText("Parcial");
  await expect(listed).toContainText("Falta voltar 5 de 100 produtos");
  expect(await period(partialDate)).toEqual(beforePartial);
  expect(await period(completionDate)).toEqual(beforeCompletion);

  const dashboard = page.getByRole("button", { name: "Painel do turno", exact: true });
  await dashboard.click();
  const services = page.getByRole("region", { name: "Serviços de terceiros" });
  const partnerRow = services.getByRole("row").filter({ hasText: partner });
  await expect(partnerRow.getByRole("cell", { name: /^5 produtos?$/ })).toBeVisible();
  await partnerRow.getByText(partner, { exact: true }).click();
  await expect(partnerRow.getByText(/5 de 100 produtos? a entregar/)).toBeVisible();
  await partnerRow.getByRole("button", { name: /Lote/ }).click();
  await expect(lot.getByText("95% concluído")).toBeVisible();

  // Replace the five damaged components at the partner before recording the last five good kits.
  await lot.getByText(/^Repor perdas do lote/).click();
  await lot.getByLabel("Data do complemento").fill(completionDate);
  await lot.getByLabel("Quantidade de reposição").fill("5");
  await lot.getByLabel("Motivo do complemento").fill("Reposição física das cinco avarias");
  await lot.getByRole("button", { name: "Registrar complemento", exact: true }).click();
  await expect(lot.getByText(/Reposição física das cinco avarias/)).toBeVisible();
  expect(await period(completionDate)).toEqual(beforeCompletion);

  // The database commits the final delivery before the client loses the reply.
  const keys: string[] = [];
  page.on("request", (request) => {
    const path = new URL(request.url()).pathname;
    if (request.method() === "PUT" && path.startsWith(entries)) keys.push(path);
  });
  await page.route(
    "**" + entries + "*",
    async (route) => {
      expect((await route.fetch()).status(), "commit final delivery").toBe(200);
      await route.abort("failed");
    },
    { times: 1 },
  );
  await fillDelivery(page, completionDate, 5, 0, "Complemento final");
  await submit.click();
  await page.getByRole("button", { name: "Reenviar registrar retorno ou perda", exact: true }).click();
  await expect(page.getByText(/Complemento final/)).toHaveCount(1);
  await expect(lot.getByText("100% concluído")).toBeVisible();
  await expect(lot.getByText("A entregar", { exact: true }).locator("..")).toContainText("0 produtos");
  await expect(lot.getByText("R$ 200,00 liberados em 30/11/2026")).toBeVisible();
  // Encerrado, o lote sai dos lotes em aberto e continua no detalhe.
  await expect(listed).toHaveCount(0);
  expect(keys).toHaveLength(2);
  expect(keys[1]).toBe(keys[0]);
  expect(await period(partialDate)).toEqual(beforePartial);
  const final = await period(completionDate);
  expect(final.total).toBe(beforeCompletion.total + 200);
  expect(final.entries).toEqual([
    expect.objectContaining({
      sourceId: shipmentId,
      date: completionDate,
      amount: "200.00",
    }),
  ]);
  const kits = await page.request.get(unit + "/production-orders/" + orderId + "/finished-receipts", { headers });
  expect(kits.status(), "read finished stock").toBe(200);
  expect(await kits.json()).toMatchObject({ received: 100, remaining: 0, stock: 100 });

  // O resumo por terceiro manda pagar o mesmo valor da Gestão; as enviadas contam as 5 do complemento.
  await page.getByRole("tab", { name: "Resumo", exact: true }).click();
  await page.getByLabel("De", { exact: true }).fill(completionDate);
  await page.getByLabel("Até", { exact: true }).fill(completionDate);
  const summary = page
    .getByRole("table", { name: "Resumo por terceiro" })
    .getByRole("row")
    .filter({ hasText: partner });
  // Sem lote por peça na fábrica, as colunas de Peças não aparecem.
  await expect(summary.getByRole("cell")).toHaveText([partner, "1", "105", "100", "5", "0", "R$ 200,00"]);
  await summary.getByRole("button", { name: partner }).click();
  const lots = page.getByRole("table", { name: "Lotes de " + partner }).getByRole("row");
  await expect(lots.filter({ hasText: "Total de" }).getByRole("cell").last()).toHaveText("R$ 200,00");

  await dashboard.click();
  await expect(services.getByRole("heading")).toBeVisible();
  await expect(services.getByText("Consultando…")).toHaveCount(0);
  await expect(partnerRow).toHaveCount(0);
  await page.getByLabel("Início do período").fill(completionDate);
  await page.getByLabel("Fim do período").fill(completionDate);
  const management = page.getByRole("region", { name: "Valor liberado a terceiros" });
  await management.getByText(/Total líquido/).click();
  const posting = management.getByRole("listitem").filter({ hasText: partner });
  await expect(posting).toHaveCount(1);
  await expect(posting).toContainText("Liberação do lote");
  await expect(posting).toContainText("100 × R$ 2,00");
  await expect(posting.getByText("R$ 200,00", { exact: true })).toBeVisible();
});
