import React from "react";
import { act, fireEvent, screen, within } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { EngineeringPage } from "../packages/engineering/src";
import { toJson } from "../packages/shared/src/api/http";
import type { Action } from "../packages/shared/src/session/PlantSession";
import { pickSheet } from "./support/pickSheet";
import { renderWithPlant } from "./support/renderWithPlant";

const item = (id: string, code: string, name: string, more: object = {}) => ({
  id,
  value: { code, name, active: true, ...more },
});
const plate = item("pl", "PL", "Placa");
const liter = item("l", "L", "Litro");
const raw = item("mdf", "MDF", "Placa crua", { unitId: "pl" });
const paint = item("tinta", "TB", "Tinta branca", { unitId: "l" });
const painted = item("pintada", "PBP", "Placa branca pintada", { unitId: "pl", isIntermediateProduct: true });
const green = item("verde", "PVP", "Placa verde pintada", { unitId: "pl", isIntermediateProduct: true });
const sheet = {
  materials: [
    { materialId: "mdf", unitId: "pl", perUnit: 1 },
    { materialId: "tinta", unitId: "l", perUnit: 0.15 },
  ],
  steps: ["pintura"],
  stageMinutes: { pintura: 10 },
};
const snapshot = {
  kind: "intermediateProduct",
  version: 1,
  publishedAt: "2026-12-08T10:00:00Z",
  intermediateProduct: painted,
  sheet,
  materials: [
    { material: raw, unit: plate, category: plate },
    { material: paint, unit: liter, category: plate },
  ],
};
const line = (materialId: string, name: string, unitCode: string, quantity: string, cost: string | null) => ({
  materialId,
  code: name,
  name,
  unitCode,
  quantity,
  unitCost: cost,
  amount: cost,
});
const cost = (version: number | null, method: string) => ({
  cost: {
    itemId: "pintada",
    version,
    method,
    inputs: [line("mdf", "Placa crua", "PL", "1", "39.60"), line("tinta", "Tinta branca", "L", "0.15", null)],
    stages: [{ name: "pintura", minutes: "10", rate: "30.00", amount: "5.00" }],
    products: "0.00",
    materials: null,
    labor: "5.00",
    total: null,
    missing: [{ gap: "price", name: "Tinta branca" }],
  },
});
const button = (name: string) => screen.getByRole("button", { name });
const change = (label: string, value: string) =>
  fireEvent.change(screen.getByLabelText(label, { exact: true, selector: "input, select" }), { target: { value } });

/** Os campos do setor Pintura: o tempo vai na etapa; a Tinta, material, vai nos insumos do produto intermediário. */
const paintFields = [
  { kind: "time", name: "Tempo" },
  { kind: "material", name: "Tinta" },
];

/**
 * Abre a Engenharia na ficha do produto intermediário Placa branca pintada, com [versions] publicadas. Sem [managed], a unidade usa as
 * concessões operacionais (abrir Custos é `costs.read`); com perfil, `costs.open`.
 */
async function openIntermediateProduct(
  versions: number[],
  actions: Action[],
  costs: Record<string, unknown> = {},
  managed = false,
) {
  const write = vi.fn();
  const reads: Record<string, unknown> = {
    "catalog/material": [raw, paint, painted, green],
    "catalog/unit": [plate, liter],
    "route-steps": [{ id: "pintura", name: "Pintura", parameters: paintFields }],
    "intermediate-products/pintada/versions": versions,
    "intermediate-products/verde/draft": { draft: null },
    "intermediate-products/pintada/versions/1": snapshot,
    "intermediate-products/pintada/draft": { draft: null },
    ...costs,
  };
  const api = vi.fn(async (path: string, method?: string, data?: unknown) => {
    if (method && method !== "GET") {
      write(path, method, JSON.parse(toJson(data)));
      // A publicação devolve o número da versão publicada.
      return path.endsWith("/publication") ? 1 : { id: "d1", revision: 1 };
    }
    return reads[path] ?? [];
  });
  renderWithPlant(<EngineeringPage />, { actions, api, managed });
  fireEvent.click(screen.getByRole("tab", { name: "Produto intermediário" }));
  await pickSheet("Produto intermediário", "PBP · Placa branca pintada");
  return { write, api };
}

test("a ficha do produto intermediário leva os insumos, as etapas com tempo e sem material, e grava rascunho e publicação", async () => {
  const { write } = await openIntermediateProduct([], ["engineering.edit", "engineering.publish"]);
  change("Produto intermediário", "Placa crua");
  expect(screen.getByText("Nenhum item encontrado")).toBeTruthy();
  change("Insumo do produto intermediário", "a");
  fireEvent.click(button("TB · Tinta branca"));
  change("Quantidade por unidade", "0.15");
  expect(screen.getByText("L")).toBeTruthy();
  fireEvent.click(screen.getByRole("checkbox", { name: "Pintura" }));
  // O material da etapa do produto intermediário vai no insumo: o cartão só avisa.
  expect(screen.getByText("Tinta (material): informe nos insumos do produto intermediário.")).toBeTruthy();
  expect(screen.queryByLabelText("Quantidade de Tinta por unidade")).toBeNull();
  change("Tempo (min)", "10");
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  const time = { kind: "time", name: "Tempo", minutes: 10 };
  const body = {
    materials: [{ materialId: "tinta", unitId: "l", perUnit: 0.15 }],
    steps: [{ name: "Pintura", sectorId: "pintura", parameters: [time] }],
  };
  expect(write).toHaveBeenCalledWith("intermediate-products/pintada/drafts", "POST", body);
  expect(screen.getByText("Rascunho salvo.")).toBeTruthy();
  await act(async () => {
    fireEvent.click(button("Publicar ficha"));
  });
  expect(screen.getByText("Ficha publicada: V1.")).toBeTruthy();
  expect(write).toHaveBeenLastCalledWith("intermediate-products/pintada/drafts/d1/publication", "POST", {
    revision: 1,
  });
  expect(write).toHaveBeenCalledTimes(2);
});

/** ADR 0027: a placa branca entra na verde; a lista só deixa de fora a ficha aberta, que não pode levar a si mesma. */
test("um produto intermediário entra como insumo de outro, menos nele mesmo", async () => {
  const { write } = await openIntermediateProduct([], ["engineering.edit"]);
  await pickSheet("Produto intermediário", "PVP · Placa verde pintada");
  expect(screen.getByRole("group", { name: "Insumo 1" })).toBeTruthy();
  change("Insumo do produto intermediário", "pintada");
  expect(screen.queryByRole("button", { name: "PVP · Placa verde pintada" })).toBeNull();
  fireEvent.click(button("PBP · Placa branca pintada"));
  fireEvent.click(button("Adicionar insumo"));
  fireEvent.click(screen.getAllByRole("button", { name: "Remover insumo" })[1]);
  fireEvent.click(screen.getByRole("checkbox", { name: "Pintura" }));
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  const [path, , body] = write.mock.calls[0] as [string, string, { materials: unknown[] }];
  expect(path).toBe("intermediate-products/verde/drafts");
  expect(body.materials).toEqual([{ materialId: "pintada", unitId: "pl", perUnit: 1 }]);
});

test("o insumo que falta é cadastrado no meio da ficha, que continua como estava", async () => {
  await openIntermediateProduct([], ["engineering.edit"]);
  change("Insumo do produto intermediário", "tinta");
  fireEvent.click(button("TB · Tinta branca"));
  fireEvent.click(button("Cadastrar material"));
  expect(await screen.findByRole("heading", { name: "Cadastros" })).toBeTruthy();
  expect(screen.getByLabelText<HTMLSelectElement>("Tipo").value).toBe("material");
  fireEvent.click(button("Cancelar cadastro"));
  expect(screen.getByLabelText<HTMLInputElement>("Insumo do produto intermediário").value).toBe("TB · Tinta branca");
});

/**
 * Dia na fábrica, A2-25: cada insumo diz a etapa que o consome ("Consumido em"), como o insumo da peça; sem escolha,
 * a primeira, e o pedido só leva a etapa escolhida. O apontamento de cada etapa pede então só o material dela.
 */
test("o insumo do produto intermediário escolhe a etapa em que é consumido", async () => {
  const sanding = { id: "lixamento", name: "Lixamento", parameters: [{ kind: "time", name: "Tempo" }] };
  const { write } = await openIntermediateProduct([], ["engineering.edit"], {
    "route-steps": [sanding, { id: "pintura", name: "Pintura", parameters: paintFields }],
  });
  change("Insumo do produto intermediário", "a");
  fireEvent.click(button("TB · Tinta branca"));
  fireEvent.click(screen.getByRole("checkbox", { name: "Lixamento" }));
  fireEvent.click(screen.getByRole("checkbox", { name: "Pintura" }));
  expect(screen.getByLabelText<HTMLSelectElement>("Consumido em").value).toBe("Lixamento");
  change("Consumido em", "Pintura");
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  const [, , body] = write.mock.calls[0] as [string, string, { materials: unknown[] }];
  expect(body.materials).toEqual([{ materialId: "tinta", unitId: "l", perUnit: 1, step: "Pintura" }]);
});

/** O pedido do cliente: "1 GL rende 270 placas", no lugar da fração 0,0037, com a conta ao lado. */
test("o insumo por Rendimento diz quantas placas 1 unidade rende", async () => {
  const { write } = await openIntermediateProduct([], ["engineering.edit"]);
  change("Insumo do produto intermediário", "a");
  fireEvent.click(button("TB · Tinta branca"));
  fireEvent.click(screen.getByRole("checkbox", { name: "Pintura" }));
  fireEvent.click(screen.getByRole("radio", { name: "Rendimento" }));
  expect(screen.queryByLabelText("Quantidade por unidade")).toBeNull();
  const yields = screen.getByLabelText("1 L rende");
  expect(yields.closest(".cycle-fields")?.textContent).toBe("1 L rende placas");
  change("1 L rende", "1");
  expect(yields.closest(".cycle-fields")?.textContent).toBe("1 L rende placa= 1 L por placa");
  change("1 L rende", "270");
  expect(screen.getByText("= 0,0037 L por placa")).toBeTruthy();
  // Não há "sai de": a OS leva a fração exata, e não o galão inteiro.
  expect(screen.queryByLabelText("sai de")).toBeNull();
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  const [, , body] = write.mock.calls[0] as [string, string, { materials: unknown[] }];
  expect(body.materials).toEqual([{ materialId: "tinta", unitId: "l", unitsYielded: 270 }]);
  fireEvent.click(screen.getByRole("radio", { name: "Quantidade" }));
  expect(screen.getByLabelText<HTMLInputElement>("Quantidade por unidade").value).toBe("1");
});

test("a versão publicada mostra o rendimento como foi digitado", async () => {
  const [first] = snapshot.sheet.materials;
  const yields = { materialId: "tinta", unitId: "l", perUnit: null, unitsYielded: 270 };
  const version = { ...snapshot, sheet: { ...snapshot.sheet, materials: [first, yields] } };
  await openIntermediateProduct([1], ["engineering.open"], { "intermediate-products/pintada/versions/1": version });
  const published = within(screen.getByRole("article"));
  expect(published.getByRole("row", { name: "Tinta branca 1 L a cada 270 placas Pintura" })).toBeTruthy();
});

/**
 * O produto intermediário sem versão abre direto na edição: a ficha que vem de um rascunho salvo antes diz que é dele, de quando e o que já
 * veio preenchido, para o insumo não parecer escolhido pelo sistema.
 */
test("a ficha aberta de um rascunho salvo avisa de quando ele é e o que já veio preenchido", async () => {
  const sheet = { materials: [{ materialId: "mdf", unitId: "pl", perUnit: 1 }], steps: ["Pintura"] };
  const { write } = await openIntermediateProduct([], ["engineering.edit"], {
    "intermediate-products/pintada/draft": { draft: { id: "d1", revision: 2, sheet }, savedAt: "2026-12-16T00:40:00Z" },
  });
  const notice = screen.getByRole("note", { name: "Rascunho salvo" });
  expect(notice.textContent).toContain("rascunho salvo em 15/12/2026, 21:40");
  const filled = within(notice).getAllByRole("listitem");
  expect(filled.map((block) => block.textContent)).toEqual(["Insumos: Placa crua", "Etapas: Pintura"]);
  // Sem mudança nada é gravado de novo: a data do aviso continua valendo.
  const save = () =>
    act(async () => {
      fireEvent.click(button("Salvar rascunho"));
    });
  await save();
  expect(write).not.toHaveBeenCalled();
  expect(screen.getByRole("note", { name: "Rascunho salvo" })).toBeTruthy();
  // Mudado e salvo, o rascunho passa a ser o que a pessoa acabou de fazer.
  change("Quantidade por unidade", "2");
  await save();
  expect(write).toHaveBeenCalledOnce();
  expect(screen.queryByRole("note", { name: "Rascunho salvo" })).toBeNull();
});

/** Achado 1 do manual: a ficha sem versão abre no rascunho; fora da edição, ele se retoma ou se exclui, como no produto. */
test("o rascunho do produto intermediário pode ser excluído depois de confirmar", async () => {
  const sheet = { materials: [{ materialId: "mdf", unitId: "pl", perUnit: 1 }], steps: ["Pintura"] };
  const costs = { "intermediate-products/pintada/draft": { draft: { id: "d1", revision: 2, sheet }, savedAt: null } };
  const { write, api } = await openIntermediateProduct([], ["engineering.edit"], costs);
  fireEvent.click(button("Cancelar edição"));
  expect(button("Retomar rascunho")).toBeTruthy();
  fireEvent.click(button("Excluir rascunho"));
  fireEvent.click(button("Manter rascunho"));
  expect(write).not.toHaveBeenCalled();
  api.mockImplementation(async (path: string, method?: string) => {
    if (method === "DELETE") return write(path, method);
    return path.endsWith("/draft") ? { draft: null, savedAt: null } : [];
  });
  fireEvent.click(button("Excluir rascunho"));
  await act(async () => {
    fireEvent.click(button("Excluir"));
  });
  expect(write).toHaveBeenCalledWith("intermediate-products/pintada/drafts/d1?revision=2", "DELETE");
  expect(await screen.findByRole("button", { name: "Criar composição" })).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Excluir rascunho" })).toBeNull();
});

test("o rascunho só com itens que saíram do cadastro avisa sem a lista", async () => {
  const sheet = { materials: [{ materialId: "excluída", unitId: "pl", perUnit: 1 }], steps: [] };
  await openIntermediateProduct([], ["engineering.edit"], {
    "intermediate-products/pintada/draft": { draft: { id: "d1", revision: 2, sheet }, savedAt: "2026-12-16T00:40:00Z" },
  });
  expect(screen.getByRole("note", { name: "Rascunho salvo" }).textContent).toBe(
    "Esta ficha é um rascunho salvo em 15/12/2026, 21:40, ainda não publicado.",
  );
});

test("a ficha em branco não fala de rascunho", async () => {
  await openIntermediateProduct([], ["engineering.edit"]);
  expect(screen.getByText("Composição do produto intermediário")).toBeTruthy();
  expect(screen.queryByRole("note", { name: "Rascunho salvo" })).toBeNull();
});

test("a versão publicada diz o ciclo digitado ao lado dos minutos por unidade", async () => {
  const time = { kind: "time", name: "Tempo de corte", minutes: 120, every: 474 };
  const cut = { ...snapshot, sheet: { ...snapshot.sheet, steps: [{ name: "Corte", parameters: [time] }] } };
  await openIntermediateProduct([1], ["engineering.open"], { "intermediate-products/pintada/versions/1": cut });
  const steps = within(screen.getByRole("table", { name: "Roteiro do produto intermediário" }));
  expect(
    steps.getByRole("row", { name: "Corte 0,253165 min Tempo de corte 120 min a cada 474 unidades" }),
  ).toBeTruthy();
});

test("a versão publicada mostra a composição e o custo por unidade a quem vê custos", async () => {
  const { api } = await openIntermediateProduct(
    [1],
    ["costs.open"],
    {
      "costs/items/pintada?method=average": cost(1, "average"),
      "costs/items/pintada?method=last": { cost: { ...cost(1, "last").cost, inputs: [], missing: [], total: "49.10" } },
    },
    true,
  );
  const published = screen.getByRole("article");
  // Dia na fábrica, A2-25: sem etapa marcada, o insumo é consumido na primeira.
  expect(within(published).getByRole("row", { name: "Placa crua 1 PL Pintura" })).toBeTruthy();
  expect(within(published).getByRole("row", { name: "Tinta branca 0,15 L Pintura" })).toBeTruthy();
  expect(within(published).getByRole("row", { name: "Pintura 10 min" })).toBeTruthy();
  const block = await screen.findByRole("region", { name: "Custo por unidade" });
  expect(within(block).getByText("Custo indeterminado: falta o preço de Tinta branca.")).toBeTruthy();
  expect(within(block).getAllByText("R$ 39,60")).toHaveLength(2);
  expect(within(block).getByText("R$ 30,00/h")).toBeTruthy();
  expect(within(block).getAllByText("Indeterminado")).toHaveLength(2);
  await act(async () => {
    fireEvent.change(within(block).getByLabelText("Custo dos materiais"), { target: { value: "last" } });
  });
  expect(await within(block).findByText("R$ 49,10")).toBeTruthy();
  expect(api).toHaveBeenCalledWith("costs/items/pintada?method=last", "GET", undefined, expect.anything());
  expect(screen.queryByRole("button", { name: "Editar composição" })).toBeNull();
});

test("o rascunho salvo mostra o custo antes de publicar; sem o campo de custos o bloco some", async () => {
  await openIntermediateProduct([1], ["engineering.edit", "costs.read"], {
    "costs/items/pintada?method=average": { cost: null },
    "costs/items/pintada?method=average&draft=d1": cost(null, "average"),
  });
  expect(screen.queryByRole("region", { name: "Custo por unidade" })).toBeNull();
  fireEvent.click(button("Editar composição"));
  expect(screen.getByDisplayValue("0,15")).toBeTruthy();
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  const block = await screen.findByRole("region", { name: "Custo por unidade" });
  expect(within(block).getByText("Custo do rascunho salvo")).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Publicar ficha" })).toBeNull();
});

test("quem não abre Custos não consulta o custo calculado", async () => {
  const { api } = await openIntermediateProduct([1], []);
  await screen.findByRole("article");
  expect(api.mock.calls.map(([path]) => path).filter((path) => path.startsWith("costs/"))).toEqual([]);
  expect(api.mock.calls.map(([path]) => path)).not.toContain("intermediate-products/pintada/draft");
});

test("o tempo cadastrado com a unidade no nome mostra a unidade uma vez só, a da ficha", async () => {
  const named = [{ kind: "time", name: "Tempo (min por peça)" }];
  await openIntermediateProduct([], ["engineering.edit"], {
    "route-steps": [{ id: "pintura", name: "Pintura", parameters: named }],
  });
  fireEvent.click(screen.getByRole("checkbox", { name: "Pintura" }));
  expect(screen.getByLabelText("Tempo (min)", { exact: true })).toBeTruthy();
  expect(screen.queryByText(/\(min por peça\)/)).toBeNull();
  change("Tempo (min)", "30");
  change("Tempo a cada (unidades)", "200");
  expect(screen.getByText("= 0,15 min por unidade")).toBeTruthy();
});

/** A segunda linha tem a unidade e a quantidade dela: preencher uma não mexe na outra. */
test("com dois insumos, mudar um não mexe no outro", async () => {
  const { write } = await openIntermediateProduct([], ["engineering.edit"]);
  const input = (index: number) => within(screen.getByRole("group", { name: "Insumo " + index }));
  const fill = (index: number, option: string, quantity: string) => {
    const fields = input(index);
    fireEvent.change(fields.getByLabelText("Insumo do produto intermediário"), { target: { value: option } });
    fireEvent.click(fields.getByRole("button", { name: option }));
    fireEvent.change(fields.getByLabelText("Quantidade por unidade"), { target: { value: quantity } });
  };
  fill(1, "MDF · Placa crua", "1");
  fireEvent.click(button("Adicionar insumo"));
  fill(2, "TB · Tinta branca", "0.15");
  expect(input(1).getByLabelText("Quantidade por unidade")).toHaveProperty("value", "1");
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write.mock.lastCall?.[2]).toMatchObject({
    materials: [
      { materialId: "mdf", unitId: "pl", perUnit: 1 },
      { materialId: "tinta", unitId: "l", perUnit: 0.15 },
    ],
  });
});

test("a ficha publicada sem etapas mostra os insumos sem a coluna da etapa e sem o roteiro", async () => {
  await openIntermediateProduct([1], ["engineering.read"], {
    "intermediate-products/pintada/versions/1": { ...snapshot, sheet: { ...sheet, steps: [], stageMinutes: {} } },
  });
  const published = await screen.findByRole("article", { name: "Composição da V1" });
  expect(within(published).getByText("Placa crua")).toBeTruthy();
  expect(within(published).queryByText("Consumido em")).toBeNull();
  expect(within(published).queryByRole("table", { name: "Roteiro do produto intermediário" })).toBeNull();
});
