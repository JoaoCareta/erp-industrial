import { expect, test, type Locator } from "@playwright/test";
import { loginToFactory } from "./catalog";

function wordLineCount(label: Locator, word: string) {
  return label.evaluate((element, word) => {
    const text = element.firstChild;
    if (text === null || text.textContent === null) throw new Error("etiqueta sem texto");
    const start = text.textContent.indexOf(word);
    const range = document.createRange();
    range.setStart(text, start);
    range.setEnd(text, start + word.length);
    return range.getClientRects().length;
  }, word);
}

test("o painel alinha as etiquetas por coluna, preserva as palavras e reserva uma linha para terceiros", async ({
  page,
}) => {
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
        rows: [{ productId: "vila", productName, version: 1, kits: 0, limitingParts }],
      },
    }),
  );
  await loginToFactory(page);
  await page.getByRole("button", { name: "Painel do turno", exact: true }).click();

  const capacity = page.getByRole("region", { name: "Capacidade de montagem" });
  const product = capacity.getByRole("button", { name: productName + " · V1" });
  const tags = capacity.getByRole("list", { name: "Componentes limitantes" }).getByRole("listitem");
  const services = page.getByRole("region", { name: "Serviços de terceiros" });
  await expect(product).toBeVisible();
  await expect(tags).toHaveText([...limitingParts.slice(0, -1), "Montagem final"]);
  const finalAssembly = tags.filter({ hasText: "Montagem final" });
  await expect(finalAssembly.locator('svg[aria-hidden="true"]')).toBeVisible();
  for (const [width, expectedColumns] of [[1600, 3], [1024], [460, 2], [320, 1]]) {
    await page.setViewportSize({ width, height: 900 });
    expect(await wordLineCount(product, "(Desmontada)")).toBe(1);
    const positions = await tags.evaluateAll((items) =>
      items.map((item) => {
        const { x, y } = item.getBoundingClientRect();
        return { x, y };
      }),
    );
    const columns = positions.filter((position) => position.y === positions[0].y).length;
    if (expectedColumns) expect(columns).toBe(expectedColumns);
    for (const [i, position] of positions.entries()) {
      expect(position.x).toBeCloseTo(positions[i % columns].x, 0);
      if (i % columns === 0 && i > 0) {
        expect(position.y).toBeGreaterThan(positions[i - 1].y);
      } else if (i % columns > 0) {
        expect(position.y).toBeCloseTo(positions[i - 1].y, 0);
        expect(position.x).toBeGreaterThan(positions[i - 1].x);
      }
    }
    const layout = await services.evaluate((card) => {
      const grid = card.parentElement;
      if (grid === null) throw new Error("cartão fora da grade");
      const previous = Array.from(grid.children).filter((child) => child !== card);
      const bounds = card.getBoundingClientRect();
      return {
        width: bounds.width,
        available: grid.clientWidth,
        gap: bounds.top - Math.max(...previous.map((child) => child.getBoundingClientRect().bottom)),
        pageWidth: document.documentElement.scrollWidth,
        // A calha da barra de rolagem fica reservada: a página ocupa a largura útil, sem rolagem lateral.
        viewport: document.documentElement.clientWidth,
      };
    });
    expect(layout.width).toBeCloseTo(layout.available, 0);
    expect(layout.gap).toBeGreaterThanOrEqual(24);
    expect(layout.pageWidth).toBeLessThanOrEqual(layout.viewport);
    expect(layout.viewport).toBeLessThanOrEqual(width);
  }

  await test.step("palavras maiores que a tela podem ser lidas ao rolar o nome e a etiqueta", async () => {
    productName = "Desmontada".repeat(10);
    const longPart = "Componente".repeat(12);
    limitingParts[0] = longPart;
    await page.getByRole("button", { name: "Atualizar painel" }).click();
    const longName = capacity.getByRole("button", { name: productName + " · V1" });
    expect(await wordLineCount(longName, productName)).toBe(1);
    const longTag = tags.filter({ hasText: longPart });
    expect(await wordLineCount(longTag, longPart)).toBe(1);
    const productScroll = await longName.evaluate((button) => {
      const container = button.parentElement;
      if (container === null) throw new Error("nome fora do contêiner");
      container.scrollLeft = container.scrollWidth;
      return container.scrollLeft;
    });
    const tagScroll = await longTag.evaluate((tag) => {
      tag.scrollLeft = tag.scrollWidth;
      return tag.scrollLeft;
    });
    expect(productScroll).toBeGreaterThan(0);
    expect(tagScroll).toBeGreaterThan(0);
    expect(await page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(320);
  });
});
