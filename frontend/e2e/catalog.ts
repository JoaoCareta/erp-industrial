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

type StoredSector = { id: string; name: string; revision: number };

/** O setor [name]: o cadastrado agora ou, se ele já existe (409), o da lista da administração. */
async function storedSector(
  request: APIRequestContext,
  headers: { authorization: string },
  name: string,
): Promise<StoredSector> {
  const unit = "/api/units/eduk/user-administration";
  const created = await request.post(unit + "/sectors", { headers, data: { name } });
  if (created.status() !== 409) {
    expect(created.ok(), created.statusText()).toBe(true);
    return (await created.json()) as StoredSector;
  }
  const { sectors } = (await (await request.get(unit, { headers })).json()) as { sectors: StoredSector[] };
  const existing = sectors.find((s) => s.name.toLowerCase() === name.toLowerCase());
  if (!existing) throw new Error("Setor ausente: " + name);
  return existing;
}

/**
 * Cadastra um setor para cada etapa, com os [parameters] que o cartão da etapa dele mostra (por padrão, o Tempo): a ficha
 * só publica etapa com setor conhecido, e a etapa em texto (formato antigo) acha o setor pelo nome. O setor que já existe
 * é recusado com 409 (só o reenvio com a mesma chave o devolve): ele é lido da administração e recebe os parâmetros.
 */
export async function stepSectors(
  request: APIRequestContext,
  authorization: string,
  names: string[],
  parameters = [{ kind: "time", name: "Tempo" }],
) {
  const path = "/api/units/eduk/user-administration/sectors";
  const headers = { authorization };
  await Promise.all(
    names.map(async (name) => {
      const { id, revision } = await storedSector(request, headers, name);
      const updated = await request.put(path + "/" + id, { headers, data: { parameters, revision } });
      expect(updated.ok(), updated.statusText()).toBe(true);
    }),
  );
}

/** Grava e publica o rascunho da ficha em [path] ("/parts/{id}" ou "/products/{id}"). */
export async function publishSheet(request: APIRequestContext, authorization: string, path: string, sheet: object) {
  const headers = { authorization };
  const created = await request.post("/api/units/eduk" + path + "/drafts", { headers, data: sheet });
  expect(created.ok(), await created.text()).toBe(true);
  const draft = (await created.json()) as { id: string; revision: number };
  const published = await request.post("/api/units/eduk" + path + "/drafts/" + draft.id + "/publication", {
    headers,
    data: { revision: draft.revision },
  });
  expect(published.ok(), await published.text()).toBe(true);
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
      minutes: 30,
    })),
  );
  // As etapas são apontadas em ordem: cada uma só aceita o que a anterior concluiu.
  await reports.reduce(async (previous, data) => {
    await previous;
    const report = await request.put(path + "/reports/" + randomUUID(), { headers, data });
    expect(report.ok(), await report.text()).toBe(true);
  }, Promise.resolve());
}

/** Na Engenharia, abre a ficha de [name]: a aba do tipo dela, a busca com o mesmo nome e o item da lista. */
export async function openSheet(
  page: Page,
  kind: "Produto" | "Kit" | "Produto intermediário" | "Peça",
  code: string,
  name: string,
) {
  const item = code + " · " + name;
  await page.getByRole("tab", { name: kind, exact: true }).click();
  const search = page.getByRole("combobox", { name: kind, exact: true });
  await search.fill(item);
  await page.getByRole("button", { name: item, exact: true }).click();
  // A tela fica desabilitada enquanto lê a ficha, e o navegador larga o foco: ele volta à busca.
  await expect(search).toBeFocused();
}

/** As células da linha de [item] na composição da versão publicada: item, quantidade e, com peças, etapas e ficha da peça. */
export const sheetLine = (page: Page, item: string) =>
  page
    .getByRole("table", { name: "Composição", exact: true })
    .getByRole("row")
    .filter({ has: page.getByRole("cell", { name: item, exact: true }) })
    .getByRole("cell");

/** No Estoque, abre o item [id] pela tabela de saldos: os nomes se repetem no banco do E2E, e só o id escolhe o certo. */
export const openBalance = (page: Page, id: string) => page.locator("#stock-open-" + id).click();

/** O cartão da etapa [step] no roteiro em edição, achado pela legenda (o botão de arrastar com o nome da etapa). */
export const stepCard = (page: Page, step: string, scope: Page | Locator = page) =>
  scope.locator("fieldset.route-step").filter({ has: page.locator("legend").getByText(step, { exact: true }) });

/** Preenche o campo Tempo que o setor da etapa [step] cadastrou ([stepSectors]) com [minutes] minutos, no cartão dela. */
export const stepTime = (page: Page, step: string, minutes: string) =>
  stepCard(page, step).getByLabel("Tempo (min)", { exact: true }).fill(minutes);

/**
 * Economia: um material de 10 PL numa OS de 1 kit que reserva 5,5 PL e um apontamento que informa 12 PL de consumo real. A
 * baixa leva a reserva, o livre e passa deles: o físico fica em -2 PL, com alerta no painel e no estoque.
 */
export async function negativeMaterial(request: APIRequestContext, authorization: string) {
  const headers = { authorization };
  const nonce = randomUUID().slice(0, 8);
  const unit = "/api/units/eduk";
  const item = (kind: string, name: string, extra: Record<string, string> = {}) =>
    addCatalogItem(request, authorization, kind, { code: kind + "-" + nonce, name, ...extra });
  const unitId = await countingUnit(request, authorization, "PL", "Placa");
  const name = "Placa negativa " + nonce;
  const materialId = await item("material", name, { categoryId: await item("category", "Madeira " + nonce), unitId });
  const productId = await item("product", "Kit negativo " + nonce);
  const partId = await item("part", "Casinha negativa " + nonce);
  const step = "Corte negativo " + nonce;
  await stepSectors(request, authorization, [step]);
  const drafts = unit + "/products/" + productId + "/drafts";
  const draft = await request.post(drafts, {
    headers,
    data: { pieces: [{ partId, quantity: 1, steps: [step] }], materials: [{ materialId, unitId, quantity: "5.5" }] },
  });
  await expect(draft).toBeOK();
  await expect(
    await request.post(drafts + "/" + (await draft.json()).id + "/publication", { headers, data: { revision: 1 } }),
  ).toBeOK();
  const put = async (path: string, data?: object) => {
    const response = await request.put(path, { headers, data });
    expect(response.ok(), await response.text()).toBe(true);
    return response.json();
  };
  const ledger = unit + "/stock/materials/" + materialId;
  await put(ledger + "/opening/" + randomUUID(), { quantity: "10", unitId });
  const order = unit + "/production-orders/" + randomUUID();
  await put(order, { productId, version: 1, quantity: 1 });
  const number = "OS-" + String((await put(order + "/release")).number).padStart(4, "0");
  const reportId = randomUUID();
  await put(order + "/reports/" + reportId, {
    pieceIndex: 0,
    stepIndex: 0,
    quantity: 1,
    consumption: [{ materialId, quantity: "12" }],
    minutes: 30,
  });
  return { materialId, unitId, name, ledger, order, number, reportId };
}
