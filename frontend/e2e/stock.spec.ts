import { randomUUID } from "node:crypto";
import { resolve } from "node:path";
import { expect, test, type Page } from "@playwright/test";
import { addCatalogItem, countingUnit, finishRouting, loginToFactory, negativeMaterial, openBalance } from "./catalog";
import { plant, prepareVillage } from "./village";

test("inventário inicial preserva 100 placas após perder a resposta e reenviar", async ({ page }, testInfo) => {
  test.slow(); // Includes a new login, recovery after a lost reply, reload and two viewport captures.
  const authorization = await loginToFactory(page);
  const suffix = randomUUID().slice(0, 8);
  const unitCode = "PL";
  const categoryId = await addCatalogItem(page.request, authorization, "category", {
    code: "MAD-" + suffix,
    name: "Madeira",
  });
  const unitId = await countingUnit(page.request, authorization, unitCode, "Placa");
  const materialId = await addCatalogItem(page.request, authorization, "material", {
    code: "MDF-" + suffix,
    name: "Placa de MDF",
    categoryId,
    unitId,
  });

  const stock = page.getByRole("button", { name: "Estoque", exact: true });
  const search = page.getByRole("searchbox", { name: "Buscar por código ou nome", exact: true });
  const amount = page.getByLabel("Quantidade inicial", { exact: true });
  const history = page.getByRole("table", { name: "Extrato de movimentos" });
  async function expectBalances(physical: number) {
    for (const [label, expected] of [
      ["Físico", physical],
      ["Reservado", 0],
      ["Disponível", physical],
    ] as const) {
      await expect(
        page
          .locator("dl > div")
          .filter({ has: page.getByText(label, { exact: true }) })
          .locator("dd"),
      ).toHaveText(expected + " " + unitCode);
    }
  }
  const materialPath = "/api/units/eduk/stock/materials/" + materialId;
  await page.emulateMedia({ reducedMotion: "reduce" });
  await stock.click();
  await expect(page.getByRole("main")).toHaveCSS("animation-name", "none");
  // O botão de cadastro fica à direita da busca, com topo e base alinhados aos do campo.
  // Enquanto a lista carrega, a busca não aparece: só mede depois que ela chegou.
  const register = page.getByRole("button", { name: "Cadastrar material", exact: true });
  await expect(search).toBeVisible();
  const [field, button] = await Promise.all([search.boundingBox(), register.boundingBox()]);
  expect(button?.x).toBeGreaterThan((field?.x ?? 0) + (field?.width ?? 0));
  expect(Math.abs((button?.y ?? 0) - (field?.y ?? 0))).toBeLessThanOrEqual(1);
  expect(Math.abs((button?.height ?? 0) - (field?.height ?? 0))).toBeLessThanOrEqual(1);
  await openBalance(page, materialId);
  await amount.fill("100");

  // Commit the first PUT to the real database, then drop its response before it reaches the app.
  const putPaths: string[] = [];
  page.on("request", (request) => {
    const path = new URL(request.url()).pathname;
    if (request.method() === "PUT" && path.startsWith(materialPath + "/opening/")) putPaths.push(path);
  });
  await page.route(
    "**" + materialPath + "/opening/*",
    async (route) => {
      const response = await route.fetch();
      expect(response.ok()).toBe(true);
      await route.abort("failed");
    },
    { times: 1 },
  );
  await page.getByRole("button", { name: "Registrar inventário" }).click();
  await page.getByRole("button", { name: "Reenviar lançamento" }).click();
  await expect(history.getByRole("cell", { name: "100 " + unitCode, exact: true })).toHaveCount(1);
  await expect(page.locator(".stock-detail")).toHaveCSS("animation-name", "none");
  expect(putPaths).toHaveLength(2);
  expect(putPaths[1]).toBe(putPaths[0]);

  await page.reload();
  await page.emulateMedia({ reducedMotion: "no-preference" });
  await stock.click();
  await expect(page.getByRole("main")).not.toHaveCSS("animation-name", "none");
  await openBalance(page, materialId);
  await expect(history.getByRole("row")).toHaveCount(2);
  await expect(history.getByRole("cell", { name: "100 " + unitCode, exact: true })).toBeVisible();
  await expectBalances(100);
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(page.locator(".stock-detail")).not.toHaveCSS("animation-name", "none");
  await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(390);
  await page.screenshot({
    path: resolve("../reports/estoque-inventario-mobile.png"),
    fullPage: true,
    animations: "disabled",
  });
  await page.setViewportSize({ width: 1280, height: 800 });
  const screenshot = resolve("../reports/estoque-inventario-100.png");
  await page.screenshot({ fullPage: true, path: screenshot, animations: "disabled" });
  await testInfo.attach("Inventário após reabrir o estoque", {
    path: screenshot,
    contentType: "image/png",
  });

  await page.getByLabel("Quantidade de entrada", { exact: true }).fill("12");
  await page.getByRole("button", { name: "Registrar entrada" }).click();
  await expectBalances(112);
  const receiptRow = history.getByRole("row").filter({ has: page.getByRole("cell", { name: /^Entrada · / }) });
  await receiptRow.getByRole("button", { name: "Estornar", exact: true }).click();
  await page.getByRole("button", { name: "Confirmar estorno" }).click();
  await expect(history.getByRole("row")).toHaveCount(4);
  await expectBalances(100);

  const balance = await page.request.get(materialPath, { headers: { authorization } });
  expect(balance.ok()).toBe(true);
  const result = await balance.json();
  expect(result).toMatchObject({ physical: "100", reserved: "0", available: "100" });
  type Movement = { requestId: string; kind: string; quantity: string; sourceId: string | null };
  const movements: Movement[] = result.movements;
  expect(movements).toHaveLength(3);
  const opening = movements.find((movement) => movement.kind === "opening");
  const receipt = movements.find((movement) => movement.kind === "receipt");
  const reversal = movements.find((movement) => movement.kind === "reversal");
  expect(putPaths[0]).toBe(materialPath + "/opening/" + opening?.requestId);
  expect(receipt?.quantity).toBe("12");
  expect(reversal).toMatchObject({ quantity: "-12", sourceId: receipt?.requestId });
});

test("o administrador ajusta o material negativo para o que contou", async ({ page }) => {
  const authorization = await loginToFactory(page);
  const { materialId } = await negativeMaterial(page.request, authorization);
  await page.getByRole("button", { name: "Estoque", exact: true }).click();
  await openBalance(page, materialId);
  const section = page.getByRole("region", { name: "Ajuste do estoque", exact: true });
  const current = section.getByLabel("Estoque atual (PL)", { exact: true });
  const target = section.getByLabel("Ajustar para (PL)", { exact: true });
  const send = section.getByRole("button", { name: "Ajustar estoque", exact: true });
  await expect(current).toHaveValue("-2");
  // Os dois campos e o botão começam na mesma linha, com o texto embaixo de cada campo.
  const tops = await Promise.all([current, target, send].map(async (item) => (await item.boundingBox())?.y ?? 0));
  expect(Math.max(...tops) - Math.min(...tops)).toBeLessThanOrEqual(1);
  const label = await section.getByText("Ajustar para (PL)", { exact: true }).boundingBox();
  expect((label?.y ?? 0) + (label?.height ?? 0)).toBeGreaterThan((tops[1] ?? 0) + 40);
  await section.screenshot({ path: resolve("../reports/ajuste-do-estoque.png") });
  await target.fill("30");
  await send.click();
  await expect(section.getByText("Estoque ajustado.", { exact: true })).toBeVisible();
  await expect(current).toHaveValue("30");
  await expect(
    page.getByRole("table", { name: "Extrato de movimentos" }).getByRole("row", { name: /Ajuste do estoque .* 32 PL/ }),
  ).toBeVisible();
});

test("o preço em uso de Compras aparece no Estoque só para leitura", async ({ page }) => {
  const authorization = await loginToFactory(page);
  const suffix = randomUUID().slice(0, 8);
  const categoryId = await addCatalogItem(page.request, authorization, "category", {
    code: "MAD-" + suffix,
    name: "Madeira",
  });
  const unitId = await countingUnit(page.request, authorization, "PL", "Placa");
  const materialId = await addCatalogItem(page.request, authorization, "material", {
    code: "MDF-" + suffix,
    name: "Placa de MDF",
    categoryId,
    unitId,
  });
  const price = await page.request.put("/api/units/eduk/purchases/prices/" + materialId, {
    headers: { authorization },
    data: { unitId, unitPrice: "35.90" },
  });
  expect(price.ok(), await price.text()).toBe(true);

  await page.getByRole("button", { name: "Estoque", exact: true }).click();
  await openBalance(page, materialId);
  await expect(
    page.getByText(/^Preço em uso: R\$\s35,90 por PL · digitado em \d{2}\/\d{2}\/\d{4}\. O preço muda em Compras\.$/),
  ).toBeVisible();
  // O custo do inventário inicial saiu do Estoque: nada de campo de preço aqui.
  await page.getByLabel("Quantidade inicial", { exact: true }).fill("10");
  await page.getByRole("button", { name: "Registrar inventário" }).click();
  await expect(page.getByRole("table", { name: "Extrato de movimentos" }).getByRole("row")).toHaveCount(2);
  await expect(page.getByText(/Custo do inventário inicial|Custo unitário/)).toHaveCount(0);
  await expect(page.getByRole("button", { name: /Salvar (custo|preço)/ })).toHaveCount(0);
  await expect(page.getByText("Alterar preço", { exact: true })).toHaveCount(0);
});

test("peças da Vila Natalina produzidas na OS aparecem no Estoque e o administrador lança o inventário", async ({
  page,
}) => {
  test.slow(); // Publishes a 12-line sheet, finishes an order's routing and then drives the stock tab.
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const { productId } = await prepareVillage(page.request, authorization);
  const orderPath = plant + "/production-orders/" + randomUUID();
  const create = await page.request.put(orderPath, { headers, data: { productId, version: 1, quantity: 10 } });
  expect(create.ok()).toBe(true);
  expect((await page.request.put(orderPath + "/release", { headers })).ok()).toBe(true);
  await finishRouting(page.request, authorization, orderPath);

  await page.getByRole("button", { name: "Estoque", exact: true }).click();
  await page.getByRole("tab", { name: "Peças", exact: true }).click();
  await page.getByRole("combobox", { name: "Produto", exact: true }).selectOption(productId);
  // O nome da Vila se repete no banco do E2E: só o id escolhe a certa, e só ela fica na tabela.
  const row = page.getByRole("row").filter({ has: page.getByText("Chalé A Branca", { exact: true }) });
  await expect(row.getByRole("cell").nth(1)).toHaveText("10 peças");
  await row.getByRole("button", { name: "Ver Chalé A Branca", exact: true }).click();
  const origin = page.getByLabel("Origem do saldo", { exact: true }).getByText("Produzidas nas OS", { exact: true });
  await expect(origin.locator("xpath=following-sibling::dd")).toHaveText("10 peças");
  await page
    .getByRole("region", { name: "Ajuste do estoque", exact: true })
    .screenshot({ path: resolve("../reports/ajuste-do-estoque-peca.png") });
  await page.getByLabel("Operação", { exact: true }).selectOption({ label: "Inventário inicial" });
  await page.getByLabel("Quantidade de peças", { exact: true }).fill("5");
  await page.getByLabel("Motivo", { exact: true }).fill("Contagem do dia");
  await page.getByRole("button", { name: "Lançar movimento", exact: true }).click();
  await expect(page.getByText("Registro confirmado.", { exact: true })).toBeVisible();
  await page.getByRole("button", { name: "Voltar à lista", exact: true }).click();
  await expect(row.getByRole("cell").nth(1)).toHaveText("15 peças");
});

test("o responsável do estoque, sem administração, lança peças por etapa e o administrador lança com custo", async ({
  page,
  browser,
}) => {
  test.slow(); // Publishes the Vila, registers the stock keeper and drives two sessions through the parts tab.
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const { productId } = await prepareVillage(page.request, authorization);
  const login = "estoque-" + randomUUID();
  const password = "Temporaria-" + randomUUID();
  const allow = (key: string) => ({ key, decision: "allow" });
  const keeper = await page.request.post(plant + "/user-administration/people", {
    headers,
    data: {
      name: "Responsável do estoque " + login.slice(-8),
      login,
      temporaryPassword: password,
      // O módulo inteiro do Estoque menos a administração: a tela lança com `stock.write.unit`, que pede todos os campos.
      rules: ["stock.open", "stock.write", "stock.data.costs", "stock.data.people"].map(allow),
    },
  });
  expect(keeper.ok(), await keeper.text()).toBe(true);
  const launch = async (
    session: Page,
    stage: string,
    operation: string,
    quantity: string,
    left: string,
    cost?: string,
  ) => {
    // Com só o Estoque liberado, não há menu: a estação abre direto nele.
    if (session === page) await session.getByRole("button", { name: "Estoque", exact: true }).click();
    await expect(session.getByRole("heading", { level: 1, name: "Estoque", exact: true })).toBeVisible();
    await session.getByRole("tab", { name: "Peças", exact: true }).click();
    await session.getByRole("combobox", { name: "Produto", exact: true }).selectOption(productId);
    await session.getByRole("button", { name: "Ver Chalé A Branca", exact: true }).click();
    // O ajuste do estoque, só do administrador, tem a própria escolha da etapa.
    const movement = session.getByRole("group", { name: "Lançar movimento", exact: true });
    await movement.getByLabel("Etapa", { exact: true }).selectOption({ label: stage });
    await session.getByLabel("Operação", { exact: true }).selectOption({ label: operation });
    await session.getByLabel("Quantidade de peças", { exact: true }).fill(quantity);
    if (cost) await session.getByLabel("Custo unitário (R$)", { exact: true }).fill(cost);
    await session.getByLabel("Motivo", { exact: true }).fill("Contagem por etapa");
    await session.getByRole("button", { name: "Lançar movimento", exact: true }).click();
    await expect(session.getByText("Registro confirmado.", { exact: true })).toBeVisible();
    await session.getByRole("button", { name: "Voltar à lista", exact: true }).click();
    const row = session
      .getByRole("row")
      .filter({ has: session.getByText("Chalé A Branca · " + stage, { exact: true }) });
    await expect(row.getByRole("cell").nth(1)).toHaveText(left + " peças");
    return row;
  };

  // O inventário inicial é do administrador (ADR 0054); o responsável lança a perda.
  const limpeza = await launch(page, "Limpeza", "Inventário inicial", "2", "2", "1,50");
  await expect(limpeza.getByRole("cell").nth(4)).toHaveText(/^R\$\s1,50$/);
  await launch(page, "Corte Laser", "Inventário inicial", "4", "4");
  const other = await browser.newPage({ baseURL: process.env.WEB_ORIGIN || "http://localhost:18081" });
  try {
    await other.goto("/");
    await other.locator("#username").fill(login);
    await other.locator("#password").fill(password);
    await other.locator("#kc-login").click();
    const personal = "Pessoal-" + randomUUID();
    await other.locator("#password-new").fill(personal);
    await other.locator("#password-confirm").fill(personal);
    await other.locator('button[type="submit"], input[type="submit"]').first().click();
    await launch(other, "Corte Laser", "Perda confirmada", "1", "3");
  } finally {
    await other.screenshot({ path: resolve("../reports/estoque-pecas-responsavel.png"), fullPage: true });
    await other.close();
  }
});

test("o material que a produção deixou negativo volta ao saldo pela devolução de apontamento", async ({ page }) => {
  const authorization = await loginToFactory(page);
  const { materialId, ledger, order, reportId } = await negativeMaterial(page.request, authorization);
  const history = page.getByRole("table", { name: "Extrato de movimentos" });
  const negative = page.getByRole("alert").filter({ hasText: "Estoque negativo" });
  const expectBalances = async (balances: [string, string][]) => {
    for (const [label, quantity] of balances)
      await expect(
        page
          .locator("dl > div")
          .filter({ has: page.getByText(label, { exact: true }) })
          .locator("dd"),
      ).toHaveText(quantity);
  };
  await page.getByRole("button", { name: "Estoque", exact: true }).click();
  await openBalance(page, materialId);
  await expect(negative).toBeVisible();
  await expectBalances([
    ["Físico", "-2 PL"],
    ["Reservado", "0 PL"],
    ["Disponível", "-2 PL"],
  ]);
  const reversal = await page.request.put(order + "/report-reversals/" + randomUUID(), {
    headers: { authorization },
    data: { reportId },
  });
  expect(reversal.ok(), await reversal.text()).toBe(true);
  await page.reload();
  await page.getByRole("button", { name: "Estoque", exact: true }).click();
  await openBalance(page, materialId);
  // A devolução desfaz a baixa: a reserva da OS volta a 5,5 PL e o resto ao livre, sem "Estornar" na linha.
  await expectBalances([
    ["Físico", "10 PL"],
    ["Reservado", "5,5 PL"],
    ["Disponível", "4,5 PL"],
  ]);
  await expect(negative).toHaveCount(0);
  const returned = history.getByRole("row").filter({ hasText: "Devolução de apontamento" });
  await expect(returned).toContainText("12 PL");
  await expect(returned.getByRole("button", { name: "Estornar", exact: true })).toHaveCount(0);
  const balance = await (await page.request.get(ledger, { headers: { authorization } })).json();
  expect(balance.movements.map((m: { kind: string; quantity: string }) => [m.kind, m.quantity])).toEqual(
    expect.arrayContaining([
      ["consumption", "-12"],
      ["return", "12"],
    ]),
  );
});
