import { expect, test, type Page } from "@playwright/test";
import { loginToFactory } from "./catalog";

const days = (total: number) => Array.from({ length: 15 }, (_, i) => String(i === 14 ? total : 0));
const trend = (direction: string, change: string) => ({ direction, change, slope: "0.1" });
let next = 0;
function item(name: string, unit: string | null, suggestion: string, change = "0.276786", direction = "up") {
  next++;
  return {
    id: "00000000-0000-4000-8000-" + String(next).padStart(12, "0"),
    name,
    unit,
    daily: days(84),
    total: "84",
    trend: trend(direction, change),
    forecast: unit === null ? "107" : null,
    demand: "137",
    free: "1234.5",
    inProduction: unit === "pl" || unit === null ? "30" : null,
    suggestion,
    sources: [],
    lines: [],
  };
}
const view = {
  asOf: "2026-12-21T15:00:00Z",
  expiresAt: "2026-12-22T03:00:00Z",
  from: "2026-12-07",
  until: "2026-12-21",
  next: "2027-01-05",
  materials: [
    item("Placa MDF 3 mm", "pl", "2.5"),
    item("Tinta preta fosca para acabamento de brinquedo", "L", "1234.75", "-0.35", "down"),
    item("Fita", "m", "0", "0.01", "steady"),
  ],
  intermediateProducts: [item("Placa pintada preta", "pl", "3.5"), item("Placa pintada branca", "pl", "0")],
  parts: [item("Lâmina da kunai", null, "49"), item("Cabo", null, "0", "-1", "down")],
  products: [item("Kunai", null, "69"), item("Bandana", null, "0"), item("Shuriken de quatro pontas", null, "1250")],
  bundles: [item("Kit Ninja", null, "15"), item("Kit Samurai com espada e bandana", null, "0")],
};

/** Da tela larga ao celular, com os pontos em que a tabela perde as barras e vira cartão. */
const NARROWING = [1440, 1240, 1200, 1100, 980, 960, 900, 820, 768, 700, 640, 375];

/**
 * Em cada área, a célula de cada coluna (a pílula da Sugestão, o bloco da Tendência, o número) tem a mesma borda esquerda
 * e a mesma largura em todas as linhas: a regra das colunas alinhadas.
 */
async function expectColumnsAligned(page: Page, areas: string[]) {
  const section = page.getByRole("region", { name: "Tendência e sugestão da quinzena" });
  for (const name of areas) {
    const rows = await section
      .getByRole("region", { name, exact: true })
      .locator("tbody tr")
      .evaluateAll((trs) =>
        trs.map((tr) =>
          Array.from(tr.children, (cell) => {
            const { left, width } = (cell.querySelector(".suggestion, .trend") ?? cell).getBoundingClientRect();
            return { left, width };
          }),
        ),
      );
    expect(rows.length, name).toBeGreaterThan(1);
    for (const row of rows)
      row.forEach((box, column) => {
        expect(Math.abs(box.left - rows[0][column].left), name + " coluna " + column).toBeLessThanOrEqual(0.5);
        expect(Math.abs(box.width - rows[0][column].width), name + " coluna " + column).toBeLessThanOrEqual(0.5);
      });
  }
}

/** Com largura, a mesma coluna fica no mesmo ponto nas cinco tabelas, mesmo na área que não tem uma delas. */
async function expectSameColumnsInEveryArea(page: Page, areas: string[]) {
  const tables = await page
    .getByRole("region", { name: "Tendência e sugestão da quinzena" })
    .locator("thead tr")
    .evaluateAll((rows) => rows.map((tr) => Array.from(tr.children, (cell) => cell.getBoundingClientRect().left)));
  expect(tables).toHaveLength(areas.length);
  for (const [i, lefts] of tables.entries()) {
    expect(lefts, areas[i]).toHaveLength(tables[0].length);
    lefts.forEach((left, column) =>
      expect(Math.abs(left - tables[0][column]), areas[i] + " coluna " + column).toBeLessThanOrEqual(0.5),
    );
  }
}

/**
 * Nada da quinzena fica escondido: nenhuma tabela rola para o lado, a tendência e a pílula cabem inteiras e o nome tem
 * largura para ser lido (a validação achou o nome com 0 px e a Sugestão atrás da rolagem entre 600 e 1280 px).
 */
async function expectNothingClipped(page: Page, width: number) {
  await page.setViewportSize({ width, height: 900 });
  const clipped = await page
    .getByRole("region", { name: "Tendência e sugestão da quinzena" })
    .locator(".table-scroll, .trend, .suggestion")
    .evaluateAll((boxes) =>
      boxes.filter((box) => box.scrollWidth > box.clientWidth + 0.5).map((box) => box.textContent),
    );
  expect(clipped, "cortado em " + width + " px").toEqual([]);
  const names = await page
    .locator("td.fortnight-name button")
    .evaluateAll((buttons) => buttons.map((button) => button.getBoundingClientRect().width));
  expect(Math.min(...names), "nome em " + width + " px").toBeGreaterThanOrEqual(120);
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
    "página em " + width + " px",
  ).toBeLessThanOrEqual(width);
}

test("a quinzena alinha pílulas, tendências e números por coluna no Planejamento e no Painel", async ({ page }) => {
  for (const path of ["**/planning/fortnight", "**/dashboard/current/fortnight"])
    await page.route(path, (route) => route.fulfill({ json: view }));
  await loginToFactory(page);
  const areas = ["Matéria-prima", "Produto intermediário", "Peça", "Produto", "Kit"];

  await page.getByRole("button", { name: "Planejamento", exact: true }).click();
  const section = page.getByRole("region", { name: "Tendência e sugestão da quinzena" });
  await expect(section.getByRole("region")).toHaveText(areas.map((area) => new RegExp("^" + area)));
  await expect(section.getByText("Comprar 1.234,75 L")).toBeVisible();
  for (const width of [1600, 1280, 1024]) {
    await expectNothingClipped(page, width);
    await expectColumnsAligned(page, areas);
    if (width >= 1280) await expectSameColumnsInEveryArea(page, areas);
  }
  for (const width of NARROWING) await expectNothingClipped(page, width);
  await page.setViewportSize({ width: 1600, height: 900 });
  await section.getByRole("button", { name: "Kunai", exact: true }).click();
  await expect(section.getByRole("heading", { name: "Por que produzir 69 Kunai?" })).toBeVisible();
  for (const width of [768, 320]) {
    await page.setViewportSize({ width, height: 900 });
    await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
  }

  await page.setViewportSize({ width: 1280, height: 900 });
  await page.getByRole("button", { name: "Painel do turno", exact: true }).click();
  // O resumo do Painel: à vista, só o que tem sugestão; o item em dia de cada área abre em "Ver 1 em dia".
  await expect(section.getByRole("columnheader")).toHaveCount(4 * areas.length);
  await expect(section.getByRole("button", { name: "Kunai", exact: true })).toBeVisible();
  await expect(section.getByRole("button", { name: "Bandana", exact: true })).toHaveCount(0);
  const upToDate = section.getByText("Ver 1 em dia", { exact: true });
  await expect(upToDate).toHaveCount(areas.length);
  for (const area of await upToDate.all()) await area.click();
  await expect(section.getByRole("button", { name: "Bandana", exact: true })).toBeVisible();
  for (const width of [1600, 1280, 1024]) {
    await expectNothingClipped(page, width);
    await expectColumnsAligned(page, areas);
  }
  for (const width of NARROWING) await expectNothingClipped(page, width);
});
