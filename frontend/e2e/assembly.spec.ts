import { randomUUID } from "node:crypto";
import { resolve } from "node:path";
import { expect, test } from "@playwright/test";
import { addCatalogItem, loginToFactory } from "./catalog";
import { checkNotNull } from "../tests/support/checkNotNull";

test("simulação de reposição mantém a ação à direita do formulário", async ({ page }) => {
  await loginToFactory(page);
  await page.getByRole("button", { name: "Planejamento", exact: true }).click();
  const submit = page.getByRole("button", { name: "Simular reposição" });
  const form = page.locator("form").filter({ has: submit });
  const limit = page.getByLabel("Limite na unidade do material");
  for (const width of [1600, 360]) {
    await page.setViewportSize({ width, height: 900 });
    await submit.scrollIntoViewIfNeeded();
    const bounds = checkNotNull(await form.boundingBox(), "caixa do formulário");
    const button = checkNotNull(await submit.boundingBox(), "caixa do botão");
    const field = checkNotNull(await limit.boundingBox(), "caixa do campo");
    expect(Math.abs(bounds.x + bounds.width - button.x - button.width)).toBeLessThanOrEqual(1);
    if (width === 1600) {
      expect(Math.abs(field.y + field.height - button.y - button.height)).toBeLessThanOrEqual(1);
    } else {
      expect(button.y).toBeGreaterThan(field.y + field.height);
      expect(button.x + button.width).toBeLessThanOrEqual(width);
    }
  }
});

test("painel abre a ficha de montagem, simula um kit e confirma a separação pela OS", async ({ page }) => {
  test.slow();
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const unit = "/api/units/eduk";
  const suffix = randomUUID().slice(0, 8);
  const productName = "Casinha de madeira " + suffix;
  const productId = await addCatalogItem(page.request, authorization, "product", {
    code: "CASA-" + suffix,
    name: productName,
  });
  // A OS de 10 kits recebe do estoque as 20/20/10 peças dela (reserva automática, A2-26); sobram livres 6/6/4: 3 kits.
  const pieces = [];
  for (const [name, quantity, physical, reserved] of [
    ["Casinha branca com janelas de madeira", 2, 30, 4],
    ["Telhado vermelho", 2, 30, 4],
    ["Base de madeira", 1, 16, 2],
  ] as const) {
    const partId = await addCatalogItem(page.request, authorization, "part", {
      code: "PECA-" + pieces.length + "-" + suffix,
      name,
    });
    pieces.push({ partId, quantity, steps: ["Corte", "Pintura"] });
    for (const [kind, total] of [
      ["opening", physical],
      ["reserve", reserved],
    ]) {
      await expect(
        await page.request.put(unit + "/stock/parts/" + partId + "/movements/" + randomUUID(), {
          headers,
          data: { kind, quantity: total, reason: "Estoque de montagem do ensaio" },
        }),
      ).toBeOK();
    }
  }
  const drafts = unit + "/products/" + productId + "/drafts";
  const draft = await page.request.post(drafts, { headers, data: { pieces, materials: [] } });
  await expect(draft).toBeOK();
  await expect(
    await page.request.post(drafts + "/" + (await draft.json()).id + "/publication", {
      headers,
      data: { revision: 1 },
    }),
  ).toBeOK();
  const orderId = randomUUID();
  const order = unit + "/production-orders/" + orderId;
  await expect(await page.request.put(order, { headers, data: { productId, version: 1, quantity: 10 } })).toBeOK();
  await expect(await page.request.put(order + "/release", { headers })).toBeOK();

  const button = (name: string) => page.getByRole("button", { name, exact: true });
  await button("Painel do turno").click();
  await button(productName + " · V1").click();
  await expect(page.getByLabel("Ficha publicada")).toHaveValue(productId + "|1");
  // A quinzena chega depois da ficha pedida e não a tira da vista.
  const title = page.getByRole("heading", { name: "Montagem por ficha" });
  await expect(page.getByText(/^Atualizado às/)).toBeVisible();
  await expect(title).toBeFocused();
  await expect(title).toBeInViewport();
  await page.getByLabel("OS da montagem").selectOption(orderId);
  await page.getByLabel("Unidades para simular").fill("1");
  await button("Simular separação").click();
  const detail = page.getByRole("region", { name: "Detalhe de montagem" });
  // R2-06: a separação tira primeiro as peças que a OS guarda; as livres e a capacidade ficam como estão.
  await expect(detail.getByRole("heading", { name: "Capacidade de montagem: 3 unidades" })).toBeVisible();
  await expect(detail.getByText("Capacidade depois de separar: 3 unidades")).toBeVisible();
  await expect(detail.locator('td[data-label="Livres"]').first()).toHaveText("6→após separar 6");
  for (const width of [320, 768, 1024]) {
    await page.setViewportSize({ width, height: 820 });
    await expect.poll(() => page.evaluate(() => document.documentElement.scrollWidth)).toBeLessThanOrEqual(width);
    await expect(page.getByLabel("OS da montagem")).toHaveValue(orderId);
    const table = detail.getByRole("table");
    for (const cell of ["Reservadas", "Livres"]) {
      const columns = await table
        .locator('td[data-label="' + cell + '"] .piece-comparison > :nth-child(2)')
        .evaluateAll((nodes) => nodes.map((n) => n.getBoundingClientRect().x));
      expect(columns).toHaveLength(3);
      expect(Math.max(...columns) - Math.min(...columns)).toBeLessThanOrEqual(1);
    }
    await detail.screenshot({
      path: resolve("../reports/montagem-simulacao-" + width + ".png"),
      animations: "disabled",
    });
  }
  await button("Confirmar separação").click();
  await expect(detail.getByText("Separação de 1 unidade · Conferidas 0 · 1 aguardando conferência")).toBeVisible();
  await expect(detail.getByRole("heading", { name: "Capacidade de montagem: 3 unidades" })).toBeVisible();
  await expect(page.getByLabel("OS da montagem")).toHaveValue(orderId);
  await button("Cancelar separação").click();
  await page
    .getByRole("dialog", { name: "Cancelar separação?" })
    .getByRole("button", { name: "Liberar saldo" })
    .click();
  await expect(detail.getByText("Separação de 1 unidade · Conferidas 0 · Saldo liberado")).toBeVisible();
  await expect(detail.getByRole("heading", { name: "Capacidade de montagem: 3 unidades" })).toBeVisible();
  await button("Abrir conferências da OS").click();
  await expect(page.getByRole("heading", { name: productName, exact: true })).toBeVisible();
});
