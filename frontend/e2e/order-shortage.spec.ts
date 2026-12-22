import { randomUUID } from "node:crypto";
import { expect, test, type Page } from "@playwright/test";
import { loginToFactory } from "./catalog";
import { plant, prepareVillage } from "./village";

/**
 * Composição, 5.6: o aviso de falta na OS. A Vila semeada abre 150 caixas; a OS de 200 kits precisa de 200, e as placas
 * cobrem o lote. Falta 50 CX de caixa, antes de criar, na OS em rascunho e na OS liberada mesmo assim.
 */
const missing = "50 CX de Caixa 29x18x11";
const button = (page: Page, name: string) => page.getByRole("button", { name, exact: true });

/** Os dois botões têm respiro entre si, lado a lado ou um sobre o outro: colados, um clique pega o errado. */
async function expectApart(page: Page, first: string, second: string) {
  const gap = async () => {
    const [a, b] = [await button(page, first).boundingBox(), await button(page, second).boundingBox()];
    return a && b ? Math.max(b.x - a.x - a.width, b.y - a.y - a.height) : null;
  };
  await expect.poll(gap, { message: first + " × " + second }).toBeGreaterThanOrEqual(8);
}

async function chooseLot(page: Page, productId: string) {
  await button(page, "Ordens de produção").click();
  await button(page, "Nova OS").click();
  await page.getByRole("combobox", { name: "Produto", exact: true }).selectOption(productId);
  await page.getByRole("combobox", { name: "Versão da ficha", exact: true }).selectOption("1");
  await page.getByLabel("Quantidade de unidades").fill("200");
}

test("a OS de 200 Vilas com 150 caixas avisa a falta antes de criar e na OS em rascunho", async ({ page }) => {
  test.slow(); // Publish a 12-line sheet and open stock for each material before exercising the UI.
  const authorization = await loginToFactory(page);
  const { productId } = await prepareVillage(page.request, authorization);
  await chooseLot(page, productId);
  const shortage = page.getByRole("region", { name: "Faltam materiais" });
  await expect(shortage).toContainText(missing);
  await button(page, "Criar OS").click();
  // Na OS, o aviso fica no alto, um só, fora do quadro dos materiais.
  const materials = page.getByRole("region", { name: "Materiais da ordem" });
  await expect(materials).toBeVisible();
  await expect(shortage).toHaveCount(1);
  await expect(shortage).toContainText(missing);
  await expect(materials.getByRole("region", { name: "Faltam materiais" })).toHaveCount(0);
  await expect(materials.getByText("150 CX", { exact: true })).toBeVisible();
  await expect(materials.getByText("50 CX", { exact: true })).toBeVisible();
});

test("liberar mesmo assim a OS de 200 Vilas reserva as 150 caixas e mostra a falta", async ({ page }) => {
  test.slow(); // Publish a 12-line sheet and open stock for each material before exercising the UI.
  const authorization = await loginToFactory(page);
  const headers = { authorization };
  const { productId, stock } = await prepareVillage(page.request, authorization);
  const id = randomUUID();
  const created = await page.request.put(plant + "/production-orders/" + id, {
    headers,
    data: { productId, version: 1, quantity: 200 },
  });
  expect(created.ok(), await created.text()).toBe(true);
  const orderNumber = "OS-" + String((await created.json()).number).padStart(4, "0");
  await button(page, "Ordens de produção").click();
  await page.getByRole("tab", { name: "Rascunhos", exact: true }).click();
  await page.getByRole("button", { name: new RegExp(orderNumber + "\\b") }).click();
  await expectApart(page, "Voltar para ordens", "Imprimir OS");
  // Sem a escolha explícita, o servidor recusa dizendo o que falta, e a OS segue em rascunho.
  const refused = await page.request.put(plant + "/production-orders/" + id + "/release", { headers });
  expect(refused.status()).toBe(409);
  expect((await refused.json()).error).toContain("Faltam " + missing);
  await expect(page.getByRole("region", { name: "Faltam materiais" })).toContainText(missing);
  await button(page, "Liberar OS").click();
  await expect(page.getByText("Rascunho", { exact: true })).toBeVisible();
  // Com a falta conhecida, a tela só oferece o caminho que funciona.
  await expectApart(page, "Liberar mesmo assim", "Cancelar");
  await expect(button(page, "Confirmar liberação")).toHaveCount(0);
  await button(page, "Liberar mesmo assim").click();
  await expectApart(page, "Confirmar liberação com falta", "Cancelar");
  await button(page, "Confirmar liberação com falta").click();
  await expect(page.getByText("Liberada", { exact: true }).first()).toBeVisible();
  await expect(page.getByRole("heading", { name: "Reserva com falta", exact: true })).toBeVisible();
  await expect(page.getByRole("region", { name: "Faltam materiais" })).toContainText(missing);
  // A frase inteira é da folha impressa, que não leva o aviso da tela.
  const printed = page.getByText("Liberada com falta: " + missing + ".", { exact: true });
  await expect(printed).toBeHidden();
  await page.emulateMedia({ media: "print" });
  await expect(printed).toBeVisible();
  const box = stock.find((material) => material.opening === "150");
  const balance = await page.request.get(String(box?.path), { headers });
  expect(await balance.json()).toMatchObject({ physical: "150", reserved: "150", available: "0" });
});
