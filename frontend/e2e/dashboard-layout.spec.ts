import { expect, test, type Locator } from "@playwright/test";
import { loginToFactory } from "./catalog";

function wordLineCount(label: Locator, word: string) {
  return label.evaluate((element, word) => {
    const text = element.firstChild;
    if (text === null || text.textContent === null) throw new Error("texto ausente");
    const start = text.textContent.indexOf(word);
    if (start < 0) throw new Error("palavra ausente: " + word);
    const range = document.createRange();
    range.setStart(text, start);
    range.setEnd(text, start + word.length);
    return range.getClientRects().length;
  }, word);
}

/** Os 24 px entre os blocos, com meio pixel de folga para a fração da tela. */
const BLOCK_GAP = 23.5;

const box = (locator: Locator) =>
  locator.evaluate((element) => {
    const { left, right, top, bottom, width } = element.getBoundingClientRect();
    return { left, right, top, bottom, width };
  });

test("o painel alinha a capacidade por coluna, preserva as palavras e empilha os blocos curtos", async ({ page }) => {
  let productName = "Vila Natalina 1 - Vermelha (Desmontada)";
  const limitingParts = [
    "Casinha Branca",
    "Casinha Dourada",
    "Moinho Branco",
    "Moinho Dourado",
    "Igreja Branca",
    "Igreja Dourada",
    "Chalé A Branca",
    "Chalé A Dourado",
    "Chalé B Branca",
    "Chalé B Dourado",
    "Árvore Verde",
    "[MONTAGEM FINAL]",
  ];
  await page.route("**/dashboard/current/assembly", (route) =>
    route.fulfill({
      json: {
        asOf: "2026-12-01T12:00:00Z",
        rows: [
          { productId: "vila", productName, version: 2, kits: 3, limitingParts },
          { productId: "vila", productName, version: 1, kits: 1200, limitingParts: ["Casinha Branca"] },
          { productId: "trem", productName: "Trem", version: 1, kits: 1, limitingParts: ["Vagão"] },
          { productId: "barco", productName: "Barco", version: 1, kits: 0, limitingParts: ["Casco"] },
        ],
      },
    }),
  );
  await page.route("**/dashboard/current/stock-alerts", (route) =>
    route.fulfill({
      json: {
        asOf: "2026-12-01T12:00:00Z",
        rows: [{ materialId: "mdf", name: "Placa MDF", unitCode: "PL", free: "-2", orderNumber: 7 }],
      },
    }),
  );
  await loginToFactory(page);
  await page.getByRole("button", { name: "Painel do turno", exact: true }).click();

  const capacity = page.getByRole("region", { name: "Capacidade de montagem" });
  const sheet = (name: string) => capacity.getByRole("button", { name, exact: true });
  const product = sheet(productName + " · V2");
  const limitingOf = (name: string) =>
    capacity
      .getByRole("row")
      .filter({ has: page.getByRole("button", { name, exact: true }) })
      .getByRole("cell")
      .nth(2);
  const limiting = limitingOf(productName + " · V2");
  await expect(product).toBeVisible();
  await expect(limiting).toHaveText([...limitingParts.slice(0, -1), "Montagem final"].join(", "));

  await test.step("o zerado e a versão antiga ficam recolhidos, a um clique", async () => {
    await expect(sheet("Trem · V1")).toBeVisible();
    await expect(sheet("Barco · V1")).toHaveCount(0);
    await expect(sheet(productName + " · V1")).toHaveCount(0);
    await capacity.getByText("Sem peças para montar · 1 produto", { exact: true }).click();
    await capacity.getByText("Versões antigas · 1 ficha", { exact: true }).click();
    await expect(sheet("Barco · V1")).toBeVisible();
    await expect(sheet(productName + " · V1")).toBeVisible();
  });

  const negative = page.getByRole("region", { name: "Estoque negativo" });
  const services = page.getByRole("region", { name: "Serviços de terceiros" });
  const stages = page.getByRole("region", { name: "Produção por etapa" });
  for (const width of [1600, 1024, 460, 320]) {
    await page.setViewportSize({ width, height: 900 });
    expect(await wordLineCount(product, "(Desmontada)")).toBe(1);
    for (const word of ["Dourada", "Moinho", "Montagem"]) expect(await wordLineCount(limiting, word)).toBe(1);
    if (width >= 1024) {
      // As três tabelas (à vista e as duas recolhidas) têm as colunas no mesmo ponto.
      const rows = await capacity
        .locator("tbody tr")
        .evaluateAll((trs) => trs.map((tr) => Array.from(tr.children, (cell) => cell.getBoundingClientRect().left)));
      expect(rows).toHaveLength(4);
      for (const lefts of rows)
        lefts.forEach((left, column) => expect(Math.abs(left - rows[0][column])).toBeLessThanOrEqual(0.5));
    }
    const [alert, service, stage, whole] = [
      await box(negative),
      await box(services),
      await box(stages),
      await box(capacity),
    ];
    // Os blocos curtos se empilham, com a mesma borda e a mesma largura; a capacidade usa a linha inteira.
    expect(service.left).toBeCloseTo(alert.left, 0);
    expect(service.width).toBeCloseTo(alert.width, 0);
    expect(service.top - alert.bottom).toBeGreaterThanOrEqual(BLOCK_GAP);
    expect(whole.left).toBeCloseTo(alert.left, 0);
    if (width === 1600) {
      expect(stage.left).toBeGreaterThan(alert.right);
      expect(stage.top).toBeCloseTo(alert.top, 0);
      expect(whole.right).toBeCloseTo(stage.right, 0);
    } else if (width <= 460) {
      expect(stage.top - service.bottom).toBeGreaterThanOrEqual(BLOCK_GAP);
      expect(service.width).toBeCloseTo(whole.width, 0);
    }
    expect(whole.top - Math.max(service.bottom, stage.bottom)).toBeGreaterThanOrEqual(BLOCK_GAP);
    const layout = await page.evaluate(() => ({
      page: document.documentElement.scrollWidth,
      // A calha da barra de rolagem fica reservada: a página ocupa a largura útil, sem rolagem lateral.
      viewport: document.documentElement.clientWidth,
    }));
    expect(layout.page).toBeLessThanOrEqual(layout.viewport);
    expect(layout.viewport).toBeLessThanOrEqual(width);
  }

  await test.step("palavras maiores que a tela quebram dentro do cartão e continuam inteiras à vista", async () => {
    productName = "Desmontada".repeat(10);
    limitingParts[0] = "Componente".repeat(12);
    await page.getByRole("button", { name: "Atualizar", exact: true }).click();
    const longName = sheet(productName + " · V2");
    await expect(longName).toBeVisible();
    const longPart = limitingOf(productName + " · V2");
    await expect(longPart).toContainText(limitingParts[0]);
    const card = await box(capacity);
    for (const text of [longName, longPart]) {
      const { left, right } = await box(text);
      expect(left).toBeGreaterThanOrEqual(card.left);
      expect(right).toBeLessThanOrEqual(card.right);
      expect(await text.evaluate((element) => element.scrollWidth - element.clientWidth)).toBeLessThanOrEqual(1);
    }
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320);
  });
});

test("os botões dos movimentos e da Gestão têm a mesma borda e a mesma largura em todas as linhas", async ({
  page,
}) => {
  const labels = ["Tinta", "Estorno · Placa MDF branca de 15 mm · Madeireira do Vale", "Placa MDF · Madeireira"];
  const event = (kind: string, unit: string) => (label: string, i: number) => ({
    kind,
    sourceId: kind + i,
    recordId: kind + i,
    orderId: kind === "order" ? kind + i : null,
    label,
    date: "2026-12-01",
    quantity: "1",
    unit,
  });
  const events = [...labels.map(event("order", "OS")), ...labels.map(event("purchase", "R$"))];
  const posting = (label: string, i: number) => ({
    id: "p" + i,
    sourceId: "s" + i,
    dispatchId: null,
    kind: i ? "adjustment" : "shipment",
    date: "2026-12-01",
    label,
    quantity: 10 ** i,
    unitPrice: "40.00",
    amount: "400.00",
  });
  await page.route(/\/dashboard\?/, (route) => route.fulfill({ json: events }));
  await page.route("**/dashboard/management/**", (route) =>
    route.fulfill({ json: { total: "1200.00", entries: labels.map(posting) } }),
  );
  await loginToFactory(page);
  await page.getByRole("button", { name: "Painel do turno", exact: true }).click();
  await page.getByText(/^Ordens criadas · 3/).click();
  await page.getByText(/^Compras líquidas/).click();
  const sales = page.getByRole("region", { name: "Valor das vendas expedidas" });
  await sales.getByText(/^Total líquido/).click();
  for (const width of [1440, 768, 375]) {
    await page.setViewportSize({ width, height: 900 });
    for (const [buttons, count] of [
      [page.locator(".shift-events li button"), 6],
      [sales.locator("li button"), 3],
    ] as const) {
      await expect(buttons).toHaveCount(count);
      const [first, ...others] = await Promise.all((await buttons.all()).map(box));
      for (const other of others) {
        expect(other.left).toBeCloseTo(first.left, 0);
        expect(other.width).toBeCloseTo(first.width, 0);
      }
    }
  }
});

test("a barra do item aberto fica embaixo dele no menu, com e sem movimento", async ({ page }) => {
  await loginToFactory(page);
  const gap = () =>
    page.evaluate(() => {
      const nav = document.querySelector(".station-nav");
      const open = nav?.querySelector("[aria-current]");
      if (!nav || !open) return Infinity;
      const bar = getComputedStyle(nav, "::after");
      const button = open.getBoundingClientRect();
      const left = nav.getBoundingClientRect().left + parseFloat(bar.left);
      return Math.abs(left - button.left) + Math.abs(parseFloat(bar.width) - button.width);
    });
  for (const reducedMotion of ["no-preference", "reduce"] as const) {
    await page.emulateMedia({ reducedMotion });
    for (const name of ["Painel do turno", "Kanban"]) {
      await page.getByRole("button", { name, exact: true }).click();
      if (reducedMotion === "reduce") expect(await gap()).toBeLessThan(1);
      else await expect.poll(gap).toBeLessThan(1);
    }
  }
});
