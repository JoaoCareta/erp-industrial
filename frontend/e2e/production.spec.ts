import { randomUUID } from "node:crypto";
import { execFileSync } from "node:child_process";
import { resolve } from "node:path";
import { expect, test, type Page } from "@playwright/test";
import {
  addCatalogItem,
  finishRouting,
  loginToFactory,
  openBalance,
  openSheet,
  sheetLine,
  stepSectors,
} from "./catalog";
import { checkNotNull } from "../tests/support/checkNotNull";
import { plant, prepareVillage, productName } from "./village";

/** O planejamento por ciclo do corte da Vila para o lote de 150 kits, aberto na ficha publicada do produto escolhido. */
async function checkCycleLoad(page: Page) {
  await page.getByText("Planejamento por ciclo", { exact: true }).click();
  await page.getByLabel("Quantidade de unidades").fill("150");
  const load = page.getByRole("table", { name: "Corte Laser · carga por ciclo da ficha publicada" });
  // Names follow the selected red variant in Estrutura Roteiros. The expected numbers
  // come from Planejamento Laser PCP C7:C17, E7:E17 and I7:I17 for the 150-kit lot.
  const expectedLoads = [
    ["Casinha Branca", 300, 4, 228],
    ["Casinha Vermelha", 300, 3, 171],
    ["Moinho Branco", 150, 5, 465],
    ["Moinho Vermelho", 150, 3, 285],
    ["Igreja Branca", 150, 5, 285],
    ["Igreja Vermelha", 150, 2, 188],
    ["Chalé A Branca", 150, 3, 180],
    ["Chalé A Vermelha", 150, 2, 186],
    ["Chalé B Branca", 150, 2, 148],
    ["Chalé B Vermelha", 150, 2, 160],
    ["Arvore Verde", 300, 3, 162],
  ] as const;
  await expect(load.locator("tbody tr")).toHaveCount(expectedLoads.length);
  for (const [name, required, cuts, minutes] of expectedLoads) {
    const cells = load
      .getByRole("row")
      .filter({ has: page.getByRole("cell", { name: name + " Tempo de corte", exact: true }) })
      .getByRole("cell");
    await expect(cells.nth(3)).toHaveText(String(required));
    await expect(cells.nth(4)).toHaveText(String(cuts));
    await expect(cells.nth(6)).toHaveText(String(minutes));
  }
  await expect(page.getByText("2.458 min · 40 h 58 min", { exact: true })).toBeVisible();
}

test("liberar a Vila Natalina reserva 30 de 100 placas brancas e mantém 70 disponíveis", async ({ page }) => {
  test.slow(); // Publish a 12-line sheet and open stock for each material before exercising the UI.
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const { productId, productCode, stock } = await prepareVillage(page.request, authorization);
  const button = (name: string) => page.getByRole("button", { name, exact: true });
  await page.emulateMedia({ reducedMotion: "no-preference" });
  await button("Engenharia").click();
  await openSheet(page, "Produto", productCode, productName);
  await checkCycleLoad(page);
  await button("Ordens de produção").click();
  await button("Nova OS").click();
  await page.getByRole("combobox", { name: "Produto", exact: true }).selectOption(productId);
  await page.getByRole("combobox", { name: "Versão da ficha", exact: true }).selectOption("1");
  await page.getByLabel("Quantidade de unidades").fill("150");
  const create = page.waitForResponse(
    (res) => res.request().method() === "PUT" && res.url().includes("/production-orders/"),
  );
  await button("Criar OS").click();
  const creation = await create;
  expect(creation.ok()).toBe(true);
  const draft = await creation.json();
  expect(draft).toMatchObject({ status: "draft", quantity: 150, version: 1 });
  await expect(page.getByRole("heading", { name: productName, exact: true })).toBeVisible();
  await expect(page.locator(".order-detail")).not.toHaveCSS("animation-name", "none");
  // Publish an unmistakably different recipe, then print the already created order.
  const productPath = plant + "/products/" + productId;
  await stepSectors(page.request, authorization, ["Roteiro exclusivo V2"]);
  const first = await (await page.request.get(productPath + "/versions/1", { headers })).json();
  const v2 = await page.request.post(productPath + "/drafts", {
    headers,
    data: {
      ...first.sheet,
      pieces: [{ ...first.sheet.pieces[0], quantity: 7, steps: ["Roteiro exclusivo V2"] }],
      materials: [{ ...first.sheet.materials[0], quantity: "0.7" }],
    },
  });
  expect(v2.ok()).toBe(true);
  const secondDraft = await v2.json();
  const published = await page.request.post(productPath + "/drafts/" + secondDraft.id + "/publication", {
    headers,
    data: { revision: secondDraft.revision },
  });
  expect(await published.json()).toBe(2);
  const orderNumber = "OS-" + String(draft.number).padStart(4, "0");
  await button("Voltar para ordens").click();
  await page.getByRole("button", { name: new RegExp(orderNumber + "\\b") }).click();
  await page.emulateMedia({ media: "print" });
  await expect(page.getByText("Ficha técnica V1", { exact: true })).toBeVisible();
  await expect(
    page
      .locator(".print-routing tbody tr")
      .first()
      .getByText(/Corte Laser/),
  ).toBeVisible();
  await expect(page.getByText("Roteiro exclusivo V2")).toHaveCount(0);
  await expect(page.locator(".print-materials")).toContainText("30 PL");
  // Dia na fábrica, A2-13: folha branca, sem as caixas escuras do tema, e a etiqueta da situação legível.
  await expect(page.locator(".order-lot")).toHaveCSS("background-color", "rgb(255, 255, 255)");
  await expect(page.locator(".order-badge")).toHaveCSS("background-color", "rgb(255, 255, 255)");
  await expect(button("Imprimir OS")).toBeHidden();
  const pdfPath = resolve("../reports/os-v1.pdf");
  await page.pdf({ format: "A4", scale: 1.15, path: pdfPath });
  execFileSync(process.env.ERP_PDF_PYTHON || "python", [
    "-I",
    resolve("../scripts/check_order_pdf.py"),
    pdfPath,
    orderNumber,
  ]);
  await page.emulateMedia({ media: "screen" });
  const whiteBefore = await page.request.get(stock[0].path, { headers });
  expect(await whiteBefore.json()).toMatchObject({ physical: "100", reserved: "0", available: "100" });
  await button("Liberar OS").click();
  await expect(page.locator(".order-confirm")).not.toHaveCSS("animation-name", "none");
  await button("Confirmar liberação").click();
  await expect(page.getByText("Liberada", { exact: true }).first()).toBeVisible();
  // A linha de cada material diz a reserva; nada foi consumido, então a reserva restante é o lote inteiro.
  const materialsPanel = page.getByRole("region", { name: "Materiais da ordem" });
  for (const amount of ["30 PL", "19,5 PL", "3 PL", "150 CX"]) {
    await expect(materialsPanel.getByRole("cell", { name: amount, exact: true })).toBeVisible();
  }
  const release = await page.request.put(creation.url() + "/release", { headers });
  expect(await release.json()).toMatchObject({ status: "released", id: draft.id, version: 1 });
  for (const material of stock) {
    const balance = await page.request.get(material.path, { headers });
    expect(await balance.json()).toMatchObject({ physical: material.opening, reserved: material.reserved });
  }
  await page.setViewportSize({ width: 1440, height: 900 });
  await page.screenshot({ path: resolve("../reports/os-vila-natalina.png"), fullPage: true, animations: "disabled" });
  await page.emulateMedia({ reducedMotion: "reduce" });
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(page.locator(".order-detail")).toHaveCSS("animation-name", "none");
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  await page.screenshot({
    path: resolve("../reports/os-vila-natalina-mobile.png"),
    fullPage: true,
    animations: "disabled",
  });
  await page.getByRole("button", { name: /^Menu · / }).click();
  await button("Estoque").click();
  await openBalance(page, stock[0].materialId);
  for (const [label, quantity] of [
    ["Físico", "100 PL"],
    ["Reservado", "30 PL"],
    ["Disponível", "70 PL"],
  ]) {
    await expect(
      page
        .locator("dl > div")
        .filter({ has: page.getByText(label, { exact: true }) })
        .locator("dd"),
    ).toHaveText(quantity);
  }
});

test("o planejamento por ciclo da Vila feita pelas fichas das peças lê o corte congelado na versão", async ({
  page,
}) => {
  test.slow(); // Publish twelve part sheets and the product before exercising the UI.
  const authorization = await loginToFactory(page);
  const { productCode } = await prepareVillage(page.request, authorization, true);
  await page.getByRole("button", { name: "Engenharia", exact: true }).click();
  await openSheet(page, "Produto", productCode, productName);
  const route = "Corte Laser → Limpeza → Emb. Parcial";
  await expect(sheetLine(page, "Chalé A Branca")).toHaveText(["Chalé A Branca", "1", route, "V1"]);
  await checkCycleLoad(page);
});

test("o corte de 60 casinhas consome 12 placas uma única vez e libera a limpeza", async ({ page }) => {
  test.slow();
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const { productId, stock } = await prepareVillage(page.request, authorization);
  const orderId = randomUUID();
  const orderPath = plant + "/production-orders/" + orderId;
  const create = await page.request.put(orderPath, { headers, data: { productId, version: 1, quantity: 150 } });
  expect(create.ok()).toBe(true);
  const release = await page.request.put(orderPath + "/release", { headers });
  expect(release.ok()).toBe(true);
  const number = "OS-" + String((await release.json()).number).padStart(4, "0");
  const button = (name: string) => page.getByRole("button", { name, exact: true });
  const card = (step: string) =>
    page
      .getByRole("region", { name: step, exact: true })
      .getByRole("button", { name: number + " · Casinha Branca · " + step, exact: true });
  const balance = async () => {
    const response = await page.request.get(stock[0].path, { headers });
    expect(response.ok()).toBe(true);
    return response.json();
  };
  expect(await balance()).toMatchObject({ physical: "100", reserved: "30", available: "70" });
  await page.emulateMedia({ reducedMotion: "no-preference" });
  await button("Kanban").click();
  await expect(page.getByRole("heading", { level: 1, name: "Kanban de produção" })).toBeVisible();
  const details = page.waitForResponse(
    (response) =>
      response.request().method() === "GET" && new URL(response.url()).pathname === orderPath + "/execution",
  );
  await card("Corte Laser").click();
  expect((await details).status()).toBe(200);
  await expect(page.locator(".work-detail")).not.toHaveCSS("animation-name", "none");
  // Início e fim da tarefa: quem inicia a etapa não informa quanto levou; o apontamento mede o tempo.
  await expect(page.getByRole("group", { name: "Quanto tempo levou", exact: true })).toBeVisible();
  await button("Iniciar etapa").click();
  await expect(page.getByText(/^Desde \d{2}:\d{2}/)).toBeVisible();
  await expect(page.getByRole("group", { name: "Quanto tempo levou", exact: true })).toHaveCount(0);
  await page.getByLabel("Peças concluídas", { exact: true }).fill("60");
  await page.getByRole("combobox", { name: "Incluir material da OS", exact: true }).selectOption(stock[0].materialId);
  await page.getByLabel("Consumo real de Placa MDF 2,5mm UF Branca", { exact: true }).fill("12");

  // Commit the report, then lose its first response. A retry must reuse the same request ID.
  const puts: string[] = [];
  const reportsPath = orderPath + "/reports/";
  page.on("request", (req) => {
    const path = new URL(req.url()).pathname;
    if (req.method() === "PUT" && path.startsWith(reportsPath)) puts.push(path);
  });
  await page.route(
    "**" + reportsPath + "*",
    async (route) => {
      const committed = await route.fetch();
      expect(committed.ok()).toBe(true);
      await route.abort("failed");
    },
    { times: 1 },
  );
  await button("Registrar apontamento").click();
  await button("Reenviar apontamento").click();
  // A repetição da chave depois que o início foi consumido devolve o gravado, com o tempo medido.
  await expect(page.getByText(/^Apontamento registrado\. Tempo medido: .+\.$/)).toBeVisible();
  await expect(
    page.getByRole("region", { name: "Apontamentos da etapa" }).getByText(/^Tempo medido: .+ · das .+ às \d{2}:\d{2}$/),
  ).toBeVisible();
  await expect(button("Iniciar etapa")).toBeVisible();
  expect(puts).toHaveLength(2);
  expect(puts[0]).toBe(puts[1]);
  const after = await balance();
  expect(after).toMatchObject({ physical: "88", reserved: "18", available: "70" });
  expect(after.movements.filter((m: { kind: string }) => m.kind === "consumption")).toEqual([
    expect.objectContaining({ quantity: "-12", orderId, reportId: puts[0].split("/").at(-1) }),
  ]);
  const execution = await page.request.get(orderPath + "/execution", { headers });
  expect(execution.ok()).toBe(true);
  const saved = await execution.json();
  expect(saved.reports).toHaveLength(1);
  expect(saved.reports[0]).toMatchObject({ startedAt: expect.any(String), workedMinutes: expect.any(Number) });
  expect(saved.reports[0].workedTyped).toBeUndefined();
  expect(saved.pieces[0].steps.slice(0, 2)).toMatchObject([
    { name: "Corte Laser", available: "240", completed: "60" },
    { name: "Limpeza", available: "60", completed: "0" },
  ]);
  for (const material of stock.slice(1)) {
    const response = await page.request.get(material.path, { headers });
    expect(await response.json()).toMatchObject({ physical: material.opening, reserved: material.reserved });
  }
  await button("Voltar ao Kanban").click();
  await expect(card("Corte Laser")).toBeVisible();
  await expect(card("Limpeza")).toBeVisible();
  await page.reload();
  await button("Kanban").click();
  await page.emulateMedia({ reducedMotion: "reduce" });
  await page.setViewportSize({ width: 390, height: 844 });
  // No celular aparece uma etapa por vez: a primeira com trabalho, até a pessoa escolher outra.
  const stage = page.getByRole("combobox", { name: "Etapa", exact: true });
  await expect(card("Corte Laser")).toBeVisible();
  await expect(card("Limpeza")).toBeHidden();
  await stage.selectOption("Limpeza");
  await expect(card("Corte Laser")).toBeHidden();
  await card("Limpeza").click();
  // O Registrar fica no pé da tela, sem rolar.
  await expect(button("Registrar apontamento")).toBeInViewport({ ratio: 1 });
  await expect(page.locator(".work-detail")).toHaveCSS("animation-name", "none");
  await expect(page.getByRole("group", { name: "Quanto tempo levou", exact: true })).toBeVisible();
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  // O tempo correndo também cabe no celular; Cancelar início apaga o início e volta o botão.
  await button("Iniciar etapa").click();
  await expect(page.getByText(/^Desde \d{2}:\d{2}/)).toBeVisible();
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  await button("Cancelar início").click();
  await expect(button("Iniciar etapa")).toBeVisible();
  await button("Abrir OS").click();
  await expect(page.getByRole("heading", { name: productName, exact: true })).toBeVisible();
  await button("Acompanhar etapas").click();
  await stage.selectOption("Limpeza");
  await expect(card("Limpeza")).toBeVisible();
  await page.getByRole("button", { name: /^Menu · / }).click();
  await button("Estoque").click();
  await openBalance(page, stock[0].materialId);
  for (const [label, quantity] of [
    ["Físico", "88 PL"],
    ["Reservado", "18 PL"],
    ["Disponível", "70 PL"],
  ]) {
    await expect(
      page
        .locator("dl > div")
        .filter({ has: page.getByText(label, { exact: true }) })
        .locator("dd"),
    ).toHaveText(quantity);
  }
});

test("conferir 30 kits da Vila dá entrada parcial e mantém a OS aberta", async ({ page }) => {
  const headers = { authorization: await loginToFactory(page) };
  const { productId } = await prepareVillage(page.request, headers.authorization);
  const path = plant + "/production-orders/" + randomUUID();
  expect((await page.request.put(path, { headers, data: { productId, quantity: 150, version: 1 } })).ok()).toBe(true);
  const order = await (await page.request.put(path + "/release", { headers })).json();
  await finishRouting(page.request, headers.authorization, path);
  await page.getByRole("button", { name: "Ordens de produção", exact: true }).click();
  await page.getByRole("button", { name: new RegExp("OS-" + String(order.number).padStart(4, "0")) }).click();
  await page.getByRole("button", { name: "Conferir produtos" }).click();
  await expect(page.locator("form.order-confirm")).not.toHaveCSS("animation-name", "none");
  await page.getByRole("spinbutton", { name: "Unidades conferidas", exact: true }).fill("30");
  await page.getByRole("button", { name: "Confirmar entrada" }).click();
  await expect(page.getByRole("status").filter({ hasText: "Entrada confirmada de 30 unidades" })).toBeVisible();
  await expect(page.getByText("Liberada", { exact: true })).toBeVisible();
  expect(await (await page.request.get(path + "/finished-receipts", { headers })).json()).toEqual({
    received: 30,
    lost: 0,
    remaining: 120,
    checkable: 120,
    stock: 30,
    missing: null,
    estimateMissing: false,
    produced: 150,
    finishedLost: 0,
    finishedLossAllowed: false,
    partnerLost: 0,
  });
  const button = (name: string) => page.getByRole("button", { name, exact: true });
  const channel = "Loja " + order.id;
  const channelId = randomUUID();
  await expect(
    await page.request.patch(plant + "/costs/channels/" + channelId, {
      headers,
      data: { name: channel, active: true },
    }),
  ).toBeOK();
  await button("Vendas").click();
  await page.getByRole("combobox", { name: "Produto", exact: true }).selectOption(productId);
  await page.getByLabel("Data", { exact: true }).fill("2026-11-27");
  await page.getByLabel("Canal", { exact: true }).selectOption(channelId);
  await page.getByLabel("Quantidade", { exact: true }).fill("10");
  await page.getByLabel("Preço unitário (R$)", { exact: true }).fill("12.50");
  await button("Registrar venda").click();
  const sale = page.getByRole("table", { name: "Histórico de vendas" }).getByRole("row").filter({ hasText: channel });
  await expect(sale).toContainText("125,00");
  await sale.getByRole("button", { name: /^Abrir venda de 27\/11\/2026, / }).click();
  const details = page.getByRole("region", { name: "Venda selecionada" });
  await details.getByLabel("Data da expedição").fill("2026-11-27");
  await details.getByLabel("Unidades a expedir").fill("10");
  await details.getByRole("button", { name: "Registrar expedição" }).click();
  await expect(details.getByRole("heading")).toContainText("Expedida");
  await button("Ordens de produção").click();
  await page.getByRole("button", { name: new RegExp("OS-" + String(order.number).padStart(4, "0")) }).click();
  await page.getByText("Corrigir conferência", { exact: true }).click();
  await page.getByRole("combobox", { name: "Conferência original", exact: true }).selectOption({ index: 1 });
  await page.getByLabel("Quantidade recontada").fill("28");
  await page.getByLabel("Motivo da correção").fill("Conferência física");
  await expect(page.getByText(/Saldo projetado: 18/)).toBeVisible();
  await button("Confirmar correção").click();
  await expect(page.getByText("18 unidades", { exact: true })).toBeVisible();
  await button("Encerrar OS").click();
  await page.getByLabel("Motivo do encerramento").fill("Fim do lote");
  await button("Confirmar encerramento").click();
  await expect(page.getByText("Encerrada", { exact: true }).first()).toBeVisible();
  expect(await (await page.request.get(path + "/finished-receipts", { headers })).json()).toEqual({
    received: 28,
    lost: 0,
    remaining: 122,
    checkable: 122,
    stock: 18,
    missing: null,
    estimateMissing: false,
    produced: 150,
    finishedLost: 0,
    finishedLossAllowed: false,
    partnerLost: 0,
  });
});

test("o roteiro do produto aponta Limpeza e Embalagem depois das peças e recebe os kits", async ({ page }) => {
  test.slow(); // Publish, release and report through the API before walking the Kanban and the receipt.
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const nonce = randomUUID().slice(0, 8);
  const item = (kind: string, name: string) =>
    addCatalogItem(page.request, authorization, kind, { code: kind + "-" + nonce, name });
  const name = "Presépio " + nonce;
  const productId = await item("product", name);
  const partId = await item("part", "Telhado " + nonce);
  await stepSectors(page.request, authorization, ["Limpeza", "Embalagem"]);
  const drafts = plant + "/products/" + productId + "/drafts";
  const draft = await page.request.post(drafts, {
    headers,
    data: {
      pieces: [{ partId, quantity: 2, steps: ["Montagem"] }],
      materials: [],
      productSteps: [
        {
          name: "Limpeza",
          sectorId: "limpeza",
          parameters: [
            { kind: "info", name: "Produto de limpeza", text: "Álcool isopropílico" },
            { kind: "time", name: "Limpar o kit", minutes: 1.5 },
          ],
        },
        { name: "Embalagem", sectorId: "embalagem", parameters: [] },
      ],
    },
  });
  await expect(draft).toBeOK();
  const publication = await page.request.post(drafts + "/" + (await draft.json()).id + "/publication", {
    headers,
    data: { revision: 1 },
  });
  expect(await publication.json()).toBe(1);
  const path = plant + "/production-orders/" + randomUUID();
  await expect(await page.request.put(path, { headers, data: { productId, version: 1, quantity: 10 } })).toBeOK();
  const order = await (await page.request.put(path + "/release", { headers })).json();
  const number = "OS-" + String(order.number).padStart(4, "0");
  const report = async (data: object) =>
    expect(
      await page.request.put(path + "/reports/" + randomUUID(), { headers, data: { ...data, minutes: 30 } }),
    ).toBeOK();
  // As 20 peças montadas completam 10 kits: a primeira etapa do produto recebe kits, não peças.
  await report({ pieceIndex: 0, stepIndex: 0, quantity: 20 });
  const button = (label: string) => page.getByRole("button", { name: label, exact: true });
  const card = (lane: string) =>
    page
      .getByRole("region", { name: lane, exact: true })
      .getByRole("button", { name: number + " · " + name + " · " + lane, exact: true });
  await button("Kanban").click();
  await expect(card("Montagem")).toHaveCount(0);
  await expect(card("Limpeza (produto)")).toContainText("10 para fazer");
  await card("Limpeza (produto)").click();
  await expect(page.getByText("Unidades no lote", { exact: true })).toBeVisible();
  await expect(page.getByText("Álcool isopropílico", { exact: true })).toBeVisible();
  await expect(page.getByText("15 min previstos (1,5 min por unidade)", { exact: true })).toBeVisible();
  // Dia na fábrica, A2-22: o roteiro do produto conta kits.
  await page.getByLabel("Unidades concluídas", { exact: true }).fill("10");
  // Sem Iniciar etapa, o apontamento pede quanto tempo levou.
  await page.getByLabel("min", { exact: true }).fill("30");
  await button("Registrar apontamento").click();
  await expect(page.getByText("Apontamento registrado.", { exact: true })).toBeVisible();
  await button("Voltar ao Kanban").click();
  await expect(card("Embalagem (produto)")).toContainText("10 para fazer");
  // O produto fica no índice seguinte ao da última peça.
  await report({ pieceIndex: 1, stepIndex: 1, quantity: 10 });
  await page.reload();
  await button("Kanban").click();
  await expect(card("Concluído")).toContainText("10 unidades concluídas");
  await button("Ordens de produção").click();
  await page.getByRole("button", { name: new RegExp(number + "\\b") }).click();
  await button("Conferir produtos").click();
  await page.getByRole("spinbutton", { name: "Unidades conferidas", exact: true }).fill("10");
  await button("Confirmar entrada").click();
  await expect(page.getByRole("status").filter({ hasText: "Entrada confirmada de 10 unidades" })).toBeVisible();
  expect(await (await page.request.get(path + "/finished-receipts", { headers })).json()).toMatchObject({
    received: 10,
    remaining: 0,
  });
});

test("o excedente do corte vai para o estoque e a OS liberada antes o recebe na etapa seguinte", async ({ page }) => {
  test.slow(); // Publish the Vila, release two orders and walk the Kanban, the reversal and the parts tab.
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const { productId } = await prepareVillage(page.request, authorization);
  // 50 kits: o lote da Casinha Branca (2 por kit) é de 100 peças.
  const release = async () => {
    const path = plant + "/production-orders/" + randomUUID();
    await expect(await page.request.put(path, { headers, data: { productId, version: 1, quantity: 50 } })).toBeOK();
    const released = await page.request.put(path + "/release", { headers });
    await expect(released).toBeOK();
    return "OS-" + String((await released.json()).number).padStart(4, "0");
  };
  const first = await release();
  const second = await release();
  const button = (name: string) => page.getByRole("button", { name, exact: true });
  const card = (number: string, step: string) =>
    page
      .getByRole("region", { name: step, exact: true })
      .getByRole("button", { name: number + " · Casinha Branca · " + step, exact: true });
  const history = page.getByRole("region", { name: "Apontamentos da etapa" });

  await test.step("a OS liberada depois corta 100 + 5 e manda o excedente para o estoque", async () => {
    await button("Kanban").click();
    await card(second, "Corte Laser").click();
    await page.getByLabel("Peças concluídas", { exact: true }).fill("105");
    await expect(
      page.getByText("O excedente de 5 peças segue para a próxima etapa ou vai para o estoque?"),
    ).toBeVisible();
    await page.getByRole("radio", { name: "Vai para o estoque", exact: true }).check();
    await page.getByLabel("h", { exact: true }).fill("1");
    await button("Registrar apontamento").click();
    // Terceiro dia, T2-06: o excedente que nasce no corte pede confirmação antes de gravar.
    await expect(
      page.getByText("Você informou 105 peças: 100 do lote e 5 de excedente para o estoque. Confirma?", {
        exact: true,
      }),
    ).toBeVisible();
    await button("Confirmar apontamento").click();
    await expect(page.getByText("Apontamento registrado.", { exact: true })).toBeVisible();
    await expect(history.getByText("100 peças + 5 excedente · estoque", { exact: true })).toBeVisible();
  });

  await test.step("o estorno é recusado: o excedente já foi reservado para a outra OS", async () => {
    await history.getByRole("button", { name: "Estornar", exact: true }).click();
    await button("Estornar apontamento").click();
    await expect(history.getByRole("alert")).toContainText("O excedente deste apontamento já saiu do estoque");
    await expect(history.getByText("Estornado", { exact: true })).toHaveCount(0);
    await button("Voltar ao Kanban").click();
  });

  await test.step("a OS liberada antes recebe as 5 na Limpeza e corta só 95", async () => {
    await expect(card(first, "Limpeza")).toContainText("5 para fazer");
    await expect(card(first, "Limpeza")).toContainText("5 do estoque");
    await expect(card(first, "Corte Laser")).toContainText("95 para fazer");
    // Pedido do cliente, 22/12: a conta do estoque no cartão e na etapa aberta.
    await expect(card(first, "Corte Laser")).toContainText("100 pedidas − 5 do estoque");
    await card(first, "Corte Laser").click();
    await expect(page.getByText("Pedido da OS", { exact: true }).locator("..")).toContainText("100");
    await expect(page.getByText("Já tem no estoque", { exact: true }).locator("..")).toContainText("− 5");
    await expect(page.getByText("Para fazer nesta etapa", { exact: true }).locator("..")).toContainText("95");
    await button("Voltar ao Kanban").click();
  });

  await test.step("o Estoque mostra a etapa Corte Laser zerada e a reserva automática no histórico", async () => {
    await button("Estoque").click();
    await page.getByRole("tab", { name: "Peças", exact: true }).click();
    await page.getByRole("combobox", { name: "Produto", exact: true }).selectOption(productId);
    const stage = page
      .getByRole("row")
      .filter({ has: page.getByText("Casinha Branca · Corte Laser", { exact: true }) });
    await expect(stage.getByRole("cell").nth(1)).toHaveText("0 peças");
    await expect(stage.getByRole("cell").nth(3)).toHaveText("0 peças");
    await button("Ver Casinha Branca").click();
    // Revisão 8: o movimento de sistema diz qual OS mandou o excedente e qual recebeu a reserva.
    const history = page.getByRole("table", { name: "Histórico da peça" }).getByRole("row");
    await expect(history.filter({ hasText: "Excedente da " + second + " · Corte Laser" })).toContainText("5");
    await expect(history.filter({ hasText: "Reserva automática para " + first + " · Corte Laser" })).toBeVisible();
  });
});

test("o real corrigido passa da reserva, é estornado, e o encerramento com perda fecha a economia da OS", async ({
  page,
}) => {
  test.slow(); // Publish one part sheet per piece, report twice in the Kanban, reverse, close and read the economy.
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const { productId, stock } = await prepareVillage(page.request, authorization, true);
  const white = stock[0];
  const plate = "Placa MDF 2,5mm UF Branca";
  // O custo médio gravado no apontamento é o preço em uso de Compras: R$ 10,00 a placa.
  const price = await page.request.put(plant + "/purchases/prices/" + white.materialId, {
    headers,
    data: { unitId: white.unitId, unitPrice: "10.00" },
  });
  expect(price.ok(), await price.text()).toBe(true);
  const orderPath = plant + "/production-orders/" + randomUUID();
  await expect(await page.request.put(orderPath, { headers, data: { productId, version: 1, quantity: 100 } })).toBeOK();
  const release = await page.request.put(orderPath + "/release", { headers });
  const number = "OS-" + String((await release.json()).number).padStart(4, "0");
  const button = (name: string) => page.getByRole("button", { name, exact: true });
  const balance = async () => (await page.request.get(white.path, { headers })).json();
  const reserved = (await balance()).reserved;
  /** [question]: o real acima do dobro do previsto pede confirmação antes de gravar (dia na fábrica, A2-16). */
  const cut = async (real: string, question?: string) => {
    await page
      .getByRole("region", { name: "Corte Laser", exact: true })
      .getByRole("button", { name: number + " · Casinha Branca · Corte Laser", exact: true })
      .click();
    await page.getByLabel("Peças concluídas", { exact: true }).fill("98");
    // O previsto exato do servidor: 98 Casinhas, 49 por placa, saem num corte de 2 placas.
    await expect(page.getByText("Previsto 2 PL", { exact: true })).toBeVisible();
    await expect(page.getByLabel("Consumo real de " + plate, { exact: true })).toHaveValue(/^2([.,]0+)?$/);
    await page.getByLabel("Consumo real de " + plate, { exact: true }).fill(real);
    await page.getByLabel("min", { exact: true }).fill("45");
    await button("Registrar apontamento").click();
    if (question) {
      await expect(page.getByText(question, { exact: true })).toBeVisible();
      await button("Confirmar apontamento").click();
    }
    await expect(page.getByText("Apontamento registrado.", { exact: true })).toBeVisible();
  };

  await test.step("o real de 102 placas passa da reserva e do livre e deixa o estoque negativo", async () => {
    await button("Kanban").click();
    await cut("102", "102 PL de " + plate + " é mais que o dobro do previsto, 2 PL. Confirma?");
    expect(await balance()).toMatchObject({ physical: "-2", reserved: "0", available: "-2" });
  });

  await test.step("o estorno devolve as peças à etapa e as 102 placas ao estoque", async () => {
    const history = page.getByRole("region", { name: "Apontamentos da etapa" });
    await history.getByRole("button", { name: "Estornar", exact: true }).click();
    await expect(page.getByText("O estorno devolve 98 peças à etapa e o consumo ao estoque.")).toBeVisible();
    await button("Estornar apontamento").click();
    await expect(page.getByText("Apontamento estornado.", { exact: true })).toBeVisible();
    await expect(history.getByText("Estornado", { exact: true })).toBeVisible();
    await expect(history.getByRole("button", { name: "Estornar", exact: true })).toHaveCount(0);
    expect(await balance()).toMatchObject({ physical: "100", reserved });
    await button("Voltar ao Kanban").click();
  });

  await test.step("o novo apontamento corrige o real para 1,5 placa: meia placa de economia", async () => {
    await cut("1,5");
    await button("Voltar ao Kanban").click();
  });

  const badge = page.locator(".consumption-badge");
  const consumptionTab = page.getByRole("tab", { name: "Consumo", exact: true });
  const orderTab = page.getByRole("tab", { name: "Ordem", exact: true });
  const materials = page.getByRole("region", { name: "Materiais da ordem" });
  const consumption = page.getByRole("table", { name: "Consumo da ordem" });
  const plateRow = consumption.getByRole("row").filter({ has: page.getByRole("button", { name: plate, exact: true }) });

  await test.step("o topo mostra a economia e abre a aba Consumo, que esconde a aba Ordem", async () => {
    await button("Ordens de produção").click();
    await page.getByRole("button", { name: new RegExp(number + "\\b") }).click();
    for (const text of ["Economia R$ 5,00", "Excesso R$ 0,00", "Economia líquida R$ 5,00"])
      await expect(badge).toContainText(text);
    await expect(materials).toBeVisible();
    await badge.click();
    await expect(consumptionTab).toHaveAttribute("aria-selected", "true");
    await expect(plateRow.getByRole("cell")).toHaveText(["2,0 PL", "1,5 PL", "-0,5 PL", "-R$ 5,00"]);
    // O display: grid das colunas não pode vencer o [hidden] da aba Ordem.
    await expect(materials).toBeHidden();
    await orderTab.click();
    await expect(materials).toBeVisible();
    await expect(consumption).toBeHidden();
  });

  await test.step("os Apontamentos da OS ficam abaixo de Peças e roteiro, sem cobrir a seção", async () => {
    const pieces = page.getByRole("region", { name: "Peças e roteiro", exact: true });
    const reports = page.getByRole("region", { name: "Apontamentos", exact: true });
    await expect(reports.getByRole("row", { name: /Casinha Branca Corte Laser/ }).first()).toBeVisible();
    const routing = checkNotNull(await pieces.boundingBox(), "caixa de Peças e roteiro");
    const history = checkNotNull(await reports.boundingBox(), "caixa dos Apontamentos");
    expect(history.y).toBeGreaterThanOrEqual(routing.y + routing.height);
  });

  await test.step("o encerramento confere a perda de um quarto de placa, que entra como excesso", async () => {
    await button("Encerrar OS").click();
    const review = page.getByRole("table", { name: "Conferência dos materiais" });
    const row = review.getByRole("row").filter({ has: page.getByRole("rowheader", { name: plate, exact: true }) });
    await expect(row.getByRole("cell").first()).toHaveText("2,0 PL");
    await page.getByLabel("Perda de " + plate, { exact: true }).fill("0,25");
    await page.getByLabel("Motivo do encerramento").fill("Fim do lote");
    await button("Confirmar encerramento").click();
    await expect(page.getByText("Encerrada", { exact: true }).first()).toBeVisible();
    for (const text of ["Economia R$ 5,00", "Excesso R$ 2,50", "Economia líquida R$ 2,50"])
      await expect(badge).toContainText(text);
    await consumptionTab.click();
    await expect(plateRow.getByRole("cell")).toHaveText(["2,00 PL", "1,75 PL", "-0,25 PL", "-R$ 2,50"]);
    await plateRow.getByRole("button", { name: plate, exact: true }).click();
    const closure = consumption.getByRole("row").filter({ has: page.getByRole("cell", { name: "Encerramento" }) });
    await expect(closure.getByRole("cell")).toHaveText(["Encerramento", "0,00 PL", "0,25 PL", "0,25 PL", "R$ 2,50"]);
    expect(Number((await balance()).physical)).toBe(100 - 1.5 - 0.25);
  });
});
