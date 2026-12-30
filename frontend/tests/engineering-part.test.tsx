import React from "react";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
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
const kilo = item("kg", "KG", "Quilo");
const painted = item("pintada", "PBP", "Placa branca pintada", { unitId: "pl", isIntermediateProduct: true });
const glue = item("cola", "COLA", "Cola", { unitId: "kg" });
const chalet = item("chale", "CHA", "Chalé");
const house = item("casinha", "CAS", "Casinha");
/** A ficha publicada antes do ADR 0023, com o bloco do laser no corpo, como a rota da versão a devolve. */
const sheet = {
  inputs: [
    { materialId: "pintada", unitId: "pl", plate: true },
    { materialId: "cola", unitId: "kg", perPiece: 0.002, step: "montagem" },
  ],
  steps: [{ name: "corte" }, { name: "montagem" }],
  stageMinutes: { montagem: 2 },
  piecesPerPlate: 33,
  minutesPerCut: 57,
};
/** O rascunho grava a etapa em registro, com o nome do setor e o tempo da montagem no parâmetro. */
const sent = {
  inputs: [
    { materialId: "pintada", unitId: "pl", piecesPerUnit: 33, unitsPerCycle: 2 },
    { ...sheet.inputs[1], perPiece: 0.01, step: "Montagem" },
  ],
  steps: [
    {
      name: "Corte Laser",
      sectorId: "corte",
      parameters: [{ kind: "time", name: "Tempo de corte", minutes: 57, every: 66 }],
    },
    { name: "Montagem", sectorId: "montagem", parameters: [{ kind: "time", name: "Montar", minutes: 2 }] },
  ],
};
const snapshot = {
  kind: "part",
  version: 1,
  publishedAt: "2026-12-08T10:00:00Z",
  part: chalet,
  sheet,
  materials: [
    { material: painted, unit: plate, category: plate },
    { material: glue, unit: kilo, category: plate },
  ],
};
const cost = {
  cost: {
    itemId: "chale",
    version: 1,
    method: "average",
    inputs: [
      { materialId: "pintada", code: "PBP", name: "Placa branca pintada", unitCode: "PL", quantity: "0.030303" },
      { materialId: "cola", code: "COLA", name: "Cola", unitCode: "KG", quantity: "0.002" },
    ].map((line) => ({ ...line, unitCost: "1.00", amount: "0.03" })),
    stages: [{ name: "corte", minutes: "0.863636", rate: "60.00", amount: "0.86" }],
    products: "0.00",
    materials: "0.48",
    labor: "0.86",
    total: "1.34",
    missing: [],
  },
};
const button = (name: string) => screen.getByRole("button", { name });
const change = (label: string, value: string) =>
  fireEvent.change(screen.getByLabelText(label, { exact: true, selector: "input, select" }), { target: { value } });
const consumedIn = () => screen.getAllByLabelText<HTMLSelectElement>("Consumido em").map((select) => select.value);

/** Os campos do setor Montagem: o tempo vai na etapa; a Cola, material, vai nos insumos da peça (decisão D1). */
const assemblyFields = [
  { kind: "time", name: "Montar" },
  { kind: "material", name: "Cola" },
];

/** O setor de corte com os campos que o cliente criou. */
const ownFields = [
  { kind: "time", name: "Tempo de corte" },
  { kind: "material", name: "Placa" },
];

const EVERY = "Tempo de corte a cada (peças)";

/** Abre a Engenharia na ficha da peça Chalé, com [versions] publicadas e as leituras de custo [costs]. */
async function openPart(versions: number[], actions: Action[], costs: Record<string, unknown> = {}) {
  const write = vi.fn();
  const reads: Record<string, unknown> = {
    "catalog/material": [painted, glue],
    "catalog/unit": [plate, kilo],
    "catalog/part": [chalet, house],
    "route-steps": [
      { id: "corte", name: "Corte Laser", parameters: ownFields },
      { id: "montagem", name: "Montagem", parameters: assemblyFields },
    ],
    "parts/chale/versions": versions,
    "parts/chale/versions/1": snapshot,
    "parts/chale/draft": { draft: null },
    "parts/casinha/draft": { draft: null },
    ...costs,
  };
  const api = vi.fn(async (path: string, method?: string, data?: unknown) => {
    if (method && method !== "GET") {
      write(path, method, data === undefined ? undefined : JSON.parse(toJson(data)));
      // A publicação e a republicação devolvem o número da versão publicada.
      return path.endsWith("publication") ? 4 : { id: "d1", revision: 1 };
    }
    return reads[path] ?? [];
  });
  renderWithPlant(<EngineeringPage />, { actions, api, managed: true });
  fireEvent.click(screen.getByRole("tab", { name: "Peça" }));
  await pickSheet("Peça", "CHA · Chalé");
  return { write, api };
}

test("a ficha da peça leva produto intermediário e matéria-prima, com Consumido em e o rendimento da placa, e grava a publicação", async () => {
  const { write } = await openPart([], ["engineering.edit", "engineering.publish"]);
  fireEvent.change(screen.getByLabelText("Insumo da peça"), { target: { value: "placa" } });
  fireEvent.click(button("PBP · Placa branca pintada"));
  fireEvent.click(screen.getByRole("radio", { name: "Rendimento" }));
  expect(screen.queryByLabelText("Quantidade por peça")).toBeNull();
  change("1 PL rende", "33");
  change("sai de", "2");
  fireEvent.click(button("Adicionar insumo"));
  fireEvent.change(screen.getAllByLabelText("Insumo da peça")[1], { target: { value: "cola" } });
  fireEvent.click(button("COLA · Cola"));
  change("Quantidade por peça", "0.0037");
  expect(screen.getByLabelText<HTMLInputElement>("Quantidade por peça").value).toBe("0,0037");
  change("Quantidade por peça", "0.01");
  expect(screen.getByText("KG")).toBeTruthy();
  fireEvent.click(screen.getByRole("checkbox", { name: "Montagem" }));
  fireEvent.click(screen.getByRole("checkbox", { name: "Corte Laser" }));
  expect(consumedIn()).toEqual(["Corte Laser", "Corte Laser"]);
  fireEvent.change(screen.getAllByLabelText("Consumido em")[1], { target: { value: "Montagem" } });
  change("Tempo de corte (min)", "57");
  change(EVERY, "66");
  const assembly = within(screen.getByRole("group", { name: "Montagem" }));
  // O material da peça vai no insumo, com "Consumido em": o cartão lista o insumo consumido na etapa.
  expect(assembly.getByText("Cola (material) · nos insumos da peça")).toBeTruthy();
  expect(assembly.getByText(/^Cola · 0,01 KG por peça/)).toBeTruthy();
  expect(assembly.queryByLabelText("Quantidade de Cola por peça")).toBeNull();
  expect(screen.queryByText(/Placa do corte|Cálculo do corte a laser|Peças por placa/)).toBeNull();
  fireEvent.change(assembly.getByLabelText("Montar (min)"), { target: { value: "2" } });
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write).toHaveBeenCalledWith("parts/chale/drafts", "POST", sent);
  await act(async () => {
    fireEvent.click(button("Publicar ficha"));
  });
  expect(write).toHaveBeenLastCalledWith("parts/chale/drafts/d1/publication", "POST", { revision: 1 });
  expect(write).toHaveBeenCalledTimes(2);
});

test("o cartão da etapa cria o insumo já consumido nela", async () => {
  await openPart([], ["engineering.edit"]);
  fireEvent.click(screen.getByRole("checkbox", { name: "Corte Laser" }));
  fireEvent.click(screen.getByRole("checkbox", { name: "Montagem" }));
  const assembly = within(screen.getByRole("group", { name: "Montagem" }));
  expect(assembly.getByText("Nenhum insumo consumido em Montagem.")).toBeTruthy();
  fireEvent.click(assembly.getByRole("button", { name: "Adicionar insumo em Montagem" }));
  expect(consumedIn()).toEqual(["Corte Laser", "Montagem"]);
  expect(screen.getAllByLabelText("Insumo da peça")).toHaveLength(2);
});

test("a versão publicada mostra os insumos, onde são consumidos e o custo por peça", async () => {
  await openPart([1], ["costs.open"], { "costs/items/chale?method=average": cost });
  const published = screen.getByRole("article");
  const inputs = within(within(published).getByRole("table", { name: "Insumos da peça" }));
  expect(inputs.getByRole("row", { name: "Placa branca pintada 1 PL a cada 33 peças, de 2 em 2 Corte" })).toBeTruthy();
  expect(inputs.getByRole("row", { name: "Cola 0,002 KG Montagem" })).toBeTruthy();
  const route = within(within(published).getByRole("table", { name: "Roteiro da peça" }));
  expect(route.getByRole("row", { name: "Corte Tempo de corte · 57 min a cada 66 peças" })).toBeTruthy();
  expect(route.getByRole("row", { name: /^Montagem/ })).toBeTruthy();
  // O custo total aparece logo no alto da ficha, ao lado do nome e da versão.
  expect(screen.getByRole("heading", { name: "Chalé · V1" }).parentElement?.textContent).toMatch(
    /Custo total por peça: R\$\s1,34/,
  );
  const block = await screen.findByRole("region", { name: "Custo por peça" });
  expect(within(block).getByRole("columnheader", { name: "Por peça" })).toBeTruthy();
  expect(within(block).getByText("Total por peça")).toBeTruthy();
  expect(within(block).getByText("R$ 1,34")).toBeTruthy();
  expect(screen.queryByRole("region", { name: "Custo por unidade" })).toBeNull();
});

const freeCut = {
  "route-steps": [{ id: "corte", name: "Corte a Laser", parameters: ownFields }],
};
test("o Tempo vale por peça ou a cada N peças, e a conta aparece ao lado do campo", async () => {
  const { write } = await openPart([], ["engineering.edit"], freeCut);
  fireEvent.click(screen.getByRole("checkbox", { name: "Corte a Laser" }));
  expect(screen.queryByText(/^= .* por peça$/)).toBeNull();
  // O "a cada" esquecido salta aos olhos: 120 min por peça.
  change("Tempo de corte (min)", "120");
  expect(screen.getByText("= 120 min por peça")).toBeTruthy();
  change(EVERY, "474");
  expect(screen.getByText("= 0,2532 min por peça")).toBeTruthy();
  fireEvent.change(screen.getByLabelText("Insumo da peça"), { target: { value: "cola" } });
  fireEvent.click(button("COLA · Cola"));
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  const parameters = [{ kind: "time", name: "Tempo de corte", minutes: 120, every: 474 }];
  const steps = [{ name: "Corte a Laser", sectorId: "corte", parameters }];
  expect(write).toHaveBeenCalledWith("parts/chale/drafts", "POST", expect.objectContaining({ steps }));
  const minutes = screen.getByLabelText<HTMLInputElement>("Tempo de corte (min)");
  const group = screen.getByText("Parâmetros de Corte a Laser").closest("details");
  // Os minutos apagados guardam o "a cada" digitado e passam a ser pedidos, mesmo com os parâmetros recolhidos.
  change("Tempo de corte (min)", "");
  if (group) group.open = false;
  const report = vi.spyOn(minutes, "reportValidity");
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect([write.mock.calls.length, minutes.validity.valueMissing, group?.open]).toEqual([1, true, true]);
  // Aberto o grupo, o navegador volta ao campo recusado, com o foco e o aviso dele.
  await waitFor(() => expect(report).toHaveBeenCalledOnce());
  expect(screen.getByLabelText<HTMLInputElement>(EVERY).value).toBe("474");
  expect(screen.queryByText(/^= .* por peça$/)).toBeNull();
});

test("a cada com vírgula ou zero mostra a frase do campo inteiro e o rascunho não sai", async () => {
  const { write } = await openPart([], ["engineering.edit"], freeCut);
  fireEvent.change(screen.getByLabelText("Insumo da peça"), { target: { value: "cola" } });
  fireEvent.click(button("COLA · Cola"));
  fireEvent.click(screen.getByRole("checkbox", { name: "Corte a Laser" }));
  change("Tempo de corte (min)", "120");
  for (const typed of ["4,5", "0"]) {
    change(EVERY, typed);
    expect(screen.getByRole("alert").textContent).toBe("Informe um número inteiro de 1 a 100.000.");
    await act(async () => {
      fireEvent.click(button("Salvar rascunho"));
    });
    expect(write).not.toHaveBeenCalled();
  }
});

test("o insumo por Rendimento diz quantas peças 1 unidade rende e de quantas em quantas sai", async () => {
  const { write } = await openPart([], ["engineering.edit"], freeCut);
  fireEvent.click(screen.getByRole("checkbox", { name: "Corte a Laser" }));
  fireEvent.change(screen.getByLabelText("Insumo da peça"), { target: { value: "placa" } });
  fireEvent.click(button("PBP · Placa branca pintada"));
  const choice = (name: string) => screen.getByRole<HTMLInputElement>("radio", { name });
  expect(choice("Quantidade").checked).toBe(true);
  fireEvent.click(choice("Rendimento"));
  expect(screen.queryByLabelText("Quantidade por peça")).toBeNull();
  const save = async () =>
    act(async () => {
      fireEvent.click(button("Salvar rascunho"));
    });
  await save();
  expect(write).not.toHaveBeenCalled();
  change("1 PL rende", "237");
  expect(screen.getByText("= 0,0042 PL por peça")).toBeTruthy();
  change("sai de", "2");
  expect(screen.getByText("em 2 PL")).toBeTruthy();
  expect(screen.getByText(/^Placa branca pintada · 1 PL a cada 237 peças, de 2 em 2/)).toBeTruthy();
  await save();
  const input = { materialId: "pintada", unitId: "pl" };
  const inputs = [{ ...input, piecesPerUnit: 237, unitsPerCycle: 2 }];
  expect(write).toHaveBeenLastCalledWith("parts/chale/drafts", "POST", expect.objectContaining({ inputs }));
  // Voltar para Quantidade limpa o rendimento: nada dele sobra escondido.
  fireEvent.click(choice("Quantidade"));
  change("Quantidade por peça", "0,5");
  await save();
  expect(write.mock.lastCall?.[2]).toMatchObject({ sheet: { inputs: [{ ...input, perPiece: 0.5 }] } });
  expect(JSON.stringify(write.mock.lastCall?.[2])).not.toContain("piecesPerUnit");
  fireEvent.click(choice("Rendimento"));
  expect(screen.getByLabelText<HTMLInputElement>("1 PL rende").value).toBe("");
  expect(screen.getByLabelText<HTMLInputElement>("sai de").value).toBe("");
});

/** Plano 1b: a TIRAS LATERAIS V1 de produção, publicada com o bloco do laser, lida e editada pelos campos do cliente. */
test("a versão publicada com o bloco do laser abre e grava pelos campos do cliente", async () => {
  const old = {
    inputs: [{ materialId: "pintada", unitId: "pl", perPiece: null, step: null, plate: true }],
    steps: [{ name: "Corte a Laser", sectorId: "corte", parameters: [], cutting: true }],
    stageMinutes: {},
    thicknessMm: 6,
    piecesPerPlate: 237,
    minutesPerCut: 120,
  };
  const { write } = await openPart([1], ["engineering.edit"], {
    ...freeCut,
    "parts/chale/versions/1": { ...snapshot, sheet: old, materials: snapshot.materials.slice(0, 1) },
  });
  const published = within(screen.getByRole("article"));
  expect(published.getByRole("row", { name: /1 PL a cada 237 peças, de 2 em 2 Corte a Laser/ })).toBeTruthy();
  expect(published.getByText("Tempo de corte · 120 min a cada 474 peças")).toBeTruthy();
  fireEvent.click(button("Editar composição"));
  const value = (label: string) => screen.getByLabelText<HTMLInputElement>(label).value;
  expect(["1 PL rende", "sai de", "Tempo de corte (min)", EVERY].map(value)).toEqual(["237", "2", "120", "474"]);
  expect(screen.getByText("Espessura (mm) · Número · 6")).toBeTruthy();
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  const time = { kind: "time", name: "Tempo de corte", minutes: 120, every: 474 };
  const thickness = { kind: "number", name: "Espessura (mm)", value: 6 };
  expect(write).toHaveBeenCalledWith("parts/chale/drafts", "POST", {
    inputs: [{ materialId: "pintada", unitId: "pl", step: "Corte a Laser", piecesPerUnit: 237, unitsPerCycle: 2 }],
    steps: [{ name: "Corte a Laser", sectorId: "corte", parameters: [time, thickness] }],
  });
});

/** A ficha de antes dos parâmetros: a etapa é só o nome, e os minutos ficam fora dela, em `stageMinutes`. */
test("a versão publicada antiga mostra os minutos de cada etapa e onde o insumo é consumido", async () => {
  const old = {
    inputs: [{ materialId: "cola", unitId: "kg", perPiece: 0.002, step: "montagem" }],
    steps: ["corte", "montagem"],
    stageMinutes: { montagem: 2 },
  };
  const version = { ...snapshot, sheet: old, materials: [{ material: glue, unit: kilo, category: plate }] };
  await openPart([1], [], { "parts/chale/versions/1": version });
  const published = within(screen.getByRole("article"));
  expect(published.getByRole("row", { name: "Cola 0,002 KG Montagem" })).toBeTruthy();
  expect(published.getByRole("row", { name: "Corte —" })).toBeTruthy();
  expect(published.getByRole("row", { name: "Montagem Tempo da etapa · 2 min por peça" })).toBeTruthy();
});

test("a versão publicada mostra o rendimento do insumo e o tempo por ciclo da etapa", async () => {
  const mdf = item("mdf", "MDF6", "MDF CRÚ 6MM", { unitId: "pl" });
  const time = { kind: "time", name: "Tempo de corte", minutes: 120, every: 474 };
  const own = {
    inputs: [{ materialId: "mdf", unitId: "pl", piecesPerUnit: 237, unitsPerCycle: 2 }],
    steps: [
      { name: "Corte a Laser", parameters: [time, { kind: "number", name: "Espessura", value: 6 }] },
      { name: "Montagem", parameters: [{ kind: "time", name: "Montar", minutes: 2 }] },
    ],
  };
  const version = { ...snapshot, sheet: own, materials: [{ material: mdf, unit: plate, category: plate }] };
  await openPart([1], [], { "parts/chale/versions/1": version });
  const published = within(screen.getByRole("article"));
  expect(
    published.getByRole("row", { name: "MDF CRÚ 6MM 1 PL a cada 237 peças, de 2 em 2 Corte a Laser" }),
  ).toBeTruthy();
  expect(published.getByText("Tempo de corte · 120 min a cada 474 peças")).toBeTruthy();
  expect(published.getByText("Montar · 2 min por peça")).toBeTruthy();
});

test("a etapa nova digitada numa peça vira opção na outra; tirá-la do roteiro volta o insumo ao padrão", async () => {
  await openPart([], ["engineering.edit"]);
  fireEvent.click(screen.getByRole("checkbox", { name: "Corte Laser" }));
  fireEvent.change(screen.getByLabelText("Nova etapa"), { target: { value: "Serigrafia" } });
  fireEvent.click(button("Incluir etapa"));
  fireEvent.change(screen.getByLabelText("Consumido em"), { target: { value: "Serigrafia" } });
  expect(consumedIn()).toEqual(["Serigrafia"]);
  fireEvent.click(screen.getByRole("checkbox", { name: "Serigrafia" }));
  expect(consumedIn()).toEqual(["Corte Laser"]);
  await pickSheet("Peça", "CAS · Casinha");
  const serigraphy = screen.getByRole<HTMLInputElement>("checkbox", { name: "Serigrafia" });
  expect(serigraphy.checked).toBe(false);
});

test("a peça republicada lista os produtos que usam a ficha anterior e publica a nova versão de cada um", async () => {
  const outdated = [
    { productId: "casa", code: "CS", name: "Casa", version: 1, partVersion: 1 },
    { productId: "vila", code: "VN2", name: "Vila Natalina 2", version: 3, partVersion: 1 },
  ];
  const latest = { "parts/chale/versions/2": { ...snapshot, version: 2 }, "parts/chale/outdated-products": outdated };
  const { write, api } = await openPart([1, 2], ["engineering.publish"], latest);
  const block = await screen.findByRole("region", { name: "Produtos desatualizados" });
  expect(within(block).getByRole("row", { name: /^Vila Natalina 2 V3 V1/ })).toBeTruthy();
  const village = within(block).getByRole("row", { name: /^Vila Natalina 2/ });
  await act(async () => {
    fireEvent.click(within(village).getByRole("button", { name: "Publicar nova versão" }));
  });
  expect(write).toHaveBeenCalledWith("products/vila/versions/3/republication", "POST", undefined);
  expect(within(block).getByText("Vila Natalina 2 V4 publicado.")).toBeTruthy();
  // Publicar relê a lista; a conta não é exata, porque a tela pode reler mais de uma vez.
  const reads = () => api.mock.calls.filter(([path]) => path === "parts/chale/outdated-products").length;
  await waitFor(() => expect(reads()).toBeGreaterThanOrEqual(2));
  await act(async () => {
    fireEvent.click(button("Consultar V1"));
  });
  expect(screen.queryByRole("region", { name: "Produtos desatualizados" })).toBeNull();
});

test("quem não publica fichas vê os produtos desatualizados sem o botão", async () => {
  const outdated = [{ productId: "vila", code: "VN2", name: "Vila Natalina 2", version: 3, partVersion: 1 }];
  await openPart([1], ["engineering.edit"], { "parts/chale/outdated-products": outdated });
  const block = await screen.findByRole("region", { name: "Produtos desatualizados" });
  expect(within(block).queryByRole("button")).toBeNull();
});

/**
 * ADR 0016: o rascunho da peça com mais casas que o campo (o antigo) grava o arredondado antes de publicar; a quantidade por
 * peça tem quatro casas (ADR 0018).
 */
test("o rascunho da peça com mais de duas casas retomado e publicado grava antes o valor arredondado", async () => {
  const precise = { ...sheet, inputs: [sheet.inputs[0], { ...sheet.inputs[1], perPiece: 0.133333 }] };
  const { write } = await openPart([1], ["engineering.edit", "engineering.publish"], {
    "parts/chale/draft": { draft: { id: "d9", revision: 4, sheet: precise }, savedAt: "2026-12-16T00:40:00Z" },
  });
  await act(async () => {
    fireEvent.click(button("Retomar rascunho"));
  });
  const filled = within(screen.getByRole("note", { name: "Rascunho salvo" })).getAllByRole("listitem");
  expect(filled.map((block) => block.textContent)).toEqual([
    "Insumos: Placa branca pintada, Cola",
    "Etapas: Corte, Montagem",
  ]);
  expect(screen.getByDisplayValue("0,1333")).toBeTruthy();
  await act(async () => {
    fireEvent.click(button("Publicar ficha"));
  });
  const [put, publication] = write.mock.calls;
  expect(put.slice(0, 2)).toEqual(["parts/chale/drafts/d9", "PUT"]);
  expect(put[2]).toMatchObject({
    revision: 4,
    sheet: {
      inputs: [
        { materialId: "pintada", piecesPerUnit: 33 },
        { materialId: "cola", perPiece: 0.1333 },
      ],
    },
  });
  expect(publication).toEqual(["parts/chale/drafts/d1/publication", "POST", { revision: 1 }]);
});

test("o rendimento é inteiro de 1 ao teto do servidor: fora dele o campo fica marcado e nada sai", async () => {
  const { write } = await openPart([], ["engineering.edit"]);
  fireEvent.change(screen.getByLabelText("Insumo da peça"), { target: { value: "placa" } });
  fireEvent.click(button("PBP · Placa branca pintada"));
  fireEvent.click(screen.getByRole("checkbox", { name: "Corte Laser" }));
  fireEvent.click(screen.getByRole("radio", { name: "Rendimento" }));
  const yields = () => screen.getByLabelText<HTMLInputElement>("1 PL rende");
  const save = () =>
    act(async () => {
      fireEvent.click(button("Salvar rascunho"));
    });
  for (const typed of ["0", "1,5", "99999999999999999999", "100001"]) {
    change("1 PL rende", typed);
    expect(yields().value).toBe(typed);
    expect(yields().getAttribute("aria-invalid")).toBe("true");
    expect(screen.getByRole("alert").textContent).toBe("Informe um número inteiro de 1 a 100.000.");
    await save();
    expect(write).not.toHaveBeenCalled();
  }
  change("1 PL rende", "100000");
  expect(yields().getAttribute("aria-invalid")).toBe("false");
  await save();
  const inputs = [{ materialId: "pintada", unitId: "pl", piecesPerUnit: 100000 }];
  expect(write).toHaveBeenCalledWith("parts/chale/drafts", "POST", expect.objectContaining({ inputs }));
});
