import { randomUUID } from "node:crypto";
import { expect, type APIRequestContext, type Locator, type Page } from "@playwright/test";

export async function loginToFactory(page: Page, user = "admin"): Promise<string> {
  const login = page.waitForRequest((request) => request.url().endsWith("/api/me/context"));
  await page.goto("/", { waitUntil: "domcontentloaded" });
  await page.locator("#username").fill(user);
  await page.locator("#password").fill("demo-industrial");
  await page.locator("#kc-login").click();
  const { authorization } = await (await login).allHeaders();
  expect(authorization).toBeTruthy();
  return authorization;
}

export async function addCatalogItem(
  request: APIRequestContext,
  authorization: string,
  kind: string,
  data: Record<string, unknown>,
): Promise<string> {
  const response = await request.post("/api/units/eduk/catalog/" + kind, {
    headers: { authorization },
    data,
  });
  expect(response.ok()).toBe(true);
  return (await response.json()).id;
}

export async function countingUnit(request: APIRequestContext, authorization: string, code: string, name: string) {
  const response = await request.get("/api/units/eduk/catalog/unit", { headers: { authorization } });
  expect(response.ok()).toBe(true);
  type Unit = { id: string; value: { code: string; active: boolean } };
  const unit = ((await response.json()) as Unit[]).find((item) => item.value.code === code);
  if (unit) {
    expect(unit.value.active).toBe(true);
    return unit.id;
  }
  return addCatalogItem(request, authorization, "unit", { code, name, dimension: "contagem" });
}

/**
 * Cadastra um setor para cada etapa: a ficha só publica etapa com setor conhecido, e a etapa em texto (formato antigo)
 * acha o setor pelo nome. O setor que já existe volta como está.
 */
export async function stepSectors(request: APIRequestContext, authorization: string, names: string[]) {
  const responses = await Promise.all(
    names.map((name) =>
      request.post("/api/units/eduk/user-administration/sectors", { headers: { authorization }, data: { name } }),
    ),
  );
  for (const response of responses) expect(response.ok(), response.statusText()).toBe(true);
}

/** Aponta todas as etapas da OS liberada: a conferência só aceita o que a última etapa concluiu. */
export async function finishRouting(request: APIRequestContext, authorization: string, path: string) {
  const headers = { authorization };
  const order = await (await request.get(path, { headers })).json();
  type Piece = { perKit: number; steps: unknown[] };
  // O roteiro do produto vem depois das peças, no índice seguinte ao da última peça, uma vez por kit.
  const product: Piece = { perKit: 1, steps: order.productSteps ?? [] };
  const reports = [...(order.pieces as Piece[]), product].flatMap((piece, pieceIndex) =>
    [...piece.steps.keys()].map((stepIndex) => ({
      pieceIndex,
      stepIndex,
      quantity: order.quantity * piece.perKit,
      consumption: null,
    })),
  );
  // As etapas são apontadas em ordem: cada uma só aceita o que a anterior concluiu.
  await reports.reduce(async (previous, data) => {
    await previous;
    const report = await request.put(path + "/reports/" + randomUUID(), { headers, data });
    expect(report.ok(), await report.text()).toBe(true);
  }, Promise.resolve());
}

/** O cartão da etapa [step] no roteiro em edição, achado pela legenda (o botão de arrastar com o nome da etapa). */
export const stepCard = (page: Page, step: string, scope: Page | Locator = page) =>
  scope.locator("fieldset.route-step").filter({ has: page.locator("legend").getByText(step, { exact: true }) });

/** Dá à etapa [step] um parâmetro Tempo com [minutes] minutos por [per] (peça, unidade ou kit), no cartão dela. */
export async function stepTime(page: Page, step: string, minutes: string, per = "peça") {
  const card = stepCard(page, step);
  await card.getByRole("button", { name: "Incluir parâmetro", exact: true }).click();
  await card.getByLabel("Nome do parâmetro", { exact: true }).fill("Tempo");
  await card.getByLabel("Minutos por " + per, { exact: true }).fill(minutes);
}
