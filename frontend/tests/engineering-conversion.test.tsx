import React from "react";
import { act, fireEvent, screen, within } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { EngineeringPage } from "../packages/engineering/src";
import { toJson } from "../packages/shared/src/api/http";
import type { Action } from "../packages/shared/src/session/PlantSession";
import { pickSheet } from "./support/pickSheet";
import { renderWithPlant } from "./support/renderWithPlant";
import { settled } from "./support/settled";

const item = (id: string, code: string, name: string, more: object = {}) => ({
  id,
  value: { code, name, active: true, ...more },
});
const village = item("vila", "VN2", "Vila");
const [chalet, house] = [item("chale", "CHA", "Chalé"), item("casinha", "CAS", "Casinha")];
const [box, kilo] = [item("cx", "CX", "Caixa"), item("kg", "KG", "Quilo")];
const [carton, glue] = [
  item("caixa", "CX-K", "Caixa do kit", { unitId: "cx" }),
  item("cola", "COLA", "Cola", { unitId: "kg" }),
];
/** A etapa como o pedido da conversão a grava: em registro, sem setor na ficha antiga. */
const step = (name: string) => ({ name, sectorId: null, parameters: [] });
const routed = { partId: "chale", quantity: 3, steps: ["Corte", "Montagem"], stageMinutes: { Montagem: 2 } };
const oldFormat = {
  pieces: [routed, { partId: "casinha", quantity: 2, steps: ["Corte"] }],
  materials: [
    { materialId: "caixa", quantity: 1, unitId: "cx" },
    { materialId: "cola", quantity: 0.01, unitId: "kg" },
  ],
};
const newFormat = { pieces: [{ partId: "chale", quantity: 3, steps: [] }], materials: [] };
const proposal = {
  version: 2,
  parts: [
    {
      partId: "chale",
      name: "Chalé",
      quantity: 3,
      sheet: { inputs: [], steps: ["Corte", "Montagem"], stageMinutes: { Montagem: 0.666667 } },
      alternatives: [
        {
          productId: "castelo",
          productName: "Castelo",
          version: 4,
          sheet: { inputs: [], steps: ["Corte", "Pintura"] },
        },
      ],
    },
    { partId: "casinha", name: "Casinha", quantity: 2, sheet: { inputs: [], steps: ["Corte"] }, alternatives: [] },
  ],
  materials: [
    { materialId: "caixa", code: "CX-K", name: "Caixa do kit", unitCode: "CX", quantity: 1 },
    { materialId: "cola", code: "COLA", name: "Cola", unitCode: "KG", quantity: 0.01 },
  ],
};
const button = (name: string) => screen.getByRole("button", { name });
const version = (n: number, sheet: object) => ({
  version: n,
  product: village,
  sheet,
  parts: [chalet, house],
  materials: [
    { material: carton, unit: box },
    { material: glue, unit: kilo },
  ],
});

/** Abre a ficha da Vila, cuja V2 é [latest] e a V1 está no formato antigo. */
async function openVillage(
  latest: object = oldFormat,
  actions: Action[] = ["engineering.edit", "engineering.publish"],
  conversion: object = proposal,
) {
  const write = vi.fn();
  let draft: unknown = null;
  const reads: Record<string, unknown> = {
    "catalog/product": [village],
    "catalog/material": [carton, glue],
    "catalog/unit": [box, kilo],
    "catalog/part": [chalet, house],
    "products/vila/versions": [1, 2],
    "products/vila/versions/1": version(1, oldFormat),
    "products/vila/versions/2": version(2, latest),
    "products/vila/conversion": conversion,
    "products/vila/versions/1/preview": { materials: [], stageMinutes: {}, pending: [] },
    "products/vila/versions/2/preview": { materials: [], stageMinutes: {}, pending: [] },
  };
  const api = vi.fn(async (path: string, method?: string, data?: unknown) => {
    if (method && method !== "GET") {
      write(path, method, JSON.parse(toJson(data)));
      draft = { id: "d1", revision: 1, sheet: newFormat };
      return { productDraft: "d1", partDrafts: { chale: "p1", casinha: "p2" } };
    }
    return path === "products/vila/draft" ? { draft } : (reads[path] ?? []);
  });
  renderWithPlant(<EngineeringPage />, { actions, api });
  await pickSheet("Produto", "VN2 · Vila");
  return write;
}

test("a conversão mostra os roteiros lado a lado, leva os itens diretos à escolha e cria só os rascunhos", async () => {
  const write = await openVillage();
  await act(async () => {
    fireEvent.click(button("Converter para fichas de peça"));
  });
  const form = await screen.findByRole("form", { name: "Converter para fichas de peça" });
  const chaletPart = within(form).getByRole("group", { name: "Chalé · 3 por unidade" });
  const own = within(chaletPart).getByRole("radio", { name: "Desta ficha Corte → Montagem 0,666667 min" });
  expect((own as HTMLInputElement).checked).toBe(true);
  fireEvent.click(within(chaletPart).getByRole("radio", { name: "Castelo V4 Corte → Pintura" }));
  fireEvent.click(within(chaletPart).getByRole("button", { name: "Adicionar insumo" }));
  fireEvent.change(within(chaletPart).getByLabelText("Insumo da peça"), { target: { value: "COLA" } });
  fireEvent.click(within(chaletPart).getByRole("button", { name: "COLA · Cola" }));
  fireEvent.change(within(chaletPart).getByLabelText("Quantidade por peça", { exact: true }), {
    target: { value: "0.01" },
  });
  const housePart = within(form).getByRole("group", { name: "Casinha · 2 por unidade" });
  expect(within(housePart).queryAllByRole("radio")).toEqual([]);
  const distribution = within(form).getByRole("group", { name: "Distribuir nas peças ou manter como item direto" });
  const glueChoice = within(distribution).getByRole("group", { name: "Cola · 0,01 KG por unidade" });
  expect(within(distribution).getByRole("group", { name: "Caixa do kit · 1 CX por unidade" })).toBeTruthy();
  fireEvent.click(within(glueChoice).getByRole("radio", { name: "Distribuir nas peças" }));
  await act(async () => {
    fireEvent.click(within(form).getByRole("button", { name: "Criar rascunhos" }));
  });
  expect(write).toHaveBeenCalledTimes(1);
  expect(write).toHaveBeenCalledWith("products/vila/conversion", "POST", {
    version: 2,
    parts: {
      chale: {
        inputs: [{ materialId: "cola", unitId: "kg", perPiece: 0.01 }],
        steps: [step("Corte"), step("Pintura")],
      },
      casinha: { inputs: [], steps: [step("Corte")] },
    },
    direct: ["caixa"],
  });
  expect(
    await screen.findByText("Rascunhos criados: publique a ficha de cada peça e depois a do produto."),
  ).toBeTruthy();
  expect(screen.queryByRole("form", { name: "Converter para fichas de peça" })).toBeNull();
  expect(await screen.findByRole("button", { name: "Retomar rascunho" })).toBeTruthy();
});

test("a quantidade inválida não sai da tela e a recusa diz de qual peça é; cancelar volta à ficha", async () => {
  const write = await openVillage();
  await act(async () => {
    fireEvent.click(button("Converter para fichas de peça"));
  });
  const form = await screen.findByRole("form", { name: "Converter para fichas de peça" });
  const chaletPart = within(form).getByRole("group", { name: "Chalé · 3 por unidade" });
  fireEvent.click(within(chaletPart).getByRole("button", { name: "Adicionar insumo" }));
  fireEvent.change(within(chaletPart).getByLabelText("Insumo da peça"), { target: { value: "COLA" } });
  fireEvent.click(within(chaletPart).getByRole("button", { name: "COLA · Cola" }));
  fireEvent.change(within(chaletPart).getByLabelText("Quantidade por peça", { exact: true }), {
    target: { value: "0" },
  });
  await act(async () => {
    fireEvent.click(within(form).getByRole("button", { name: "Criar rascunhos" }));
  });
  expect(write).not.toHaveBeenCalled();
  expect(
    screen.getByText("Chalé: Insumo 1: informe a quantidade por peça com até 12 dígitos inteiros e 4 casas decimais."),
  ).toBeTruthy();
  // ADR 0018: a quantidade por peça tem no máximo quatro casas; a 5ª é cortada enquanto se digita, como no dinheiro.
  const perPiece = within(chaletPart).getByLabelText<HTMLInputElement>("Quantidade por peça", { exact: true });
  fireEvent.change(perPiece, { target: { value: "0.00375" } });
  expect(perPiece.value).toBe("0,0037");
  fireEvent.click(within(form).getByRole("button", { name: "Cancelar conversão" }));
  expect(screen.queryByRole("form", { name: "Converter para fichas de peça" })).toBeNull();
  expect(button("Editar composição")).toBeTruthy();
  await settled();
});

test("só converte a última versão do formato antigo, e só quem edita fichas", async () => {
  await openVillage(newFormat);
  expect(screen.queryByRole("button", { name: "Converter para fichas de peça" })).toBeNull();
  await act(async () => {
    fireEvent.click(button("Consultar V1"));
  });
  expect(screen.queryByRole("button", { name: "Converter para fichas de peça" })).toBeNull();
});

/** Revisão final do PR #44: enquanto a proposta não chega, a conversão diz que está consultando, como as outras telas. */
test("a conversão mostra que está consultando enquanto a proposta não chega", async () => {
  await openVillage(oldFormat, ["engineering.edit", "engineering.publish"], new Promise(() => {}));
  await act(async () => {
    fireEvent.click(button("Converter para fichas de peça"));
  });
  expect(await screen.findByText("Consultando a conversão…")).toBeTruthy();
});

test("quem não edita fichas não vê a conversão", async () => {
  await openVillage(oldFormat, []);
  await screen.findByRole("button", { name: "Consultar V2" });
  expect(screen.queryByRole("button", { name: "Converter para fichas de peça" })).toBeNull();
});

test("a peça com ficha publicada usa essa ficha por padrão, sem rascunho; criar rascunho novo é escolha explícita", async () => {
  const publishedSheet = { inputs: [{ materialId: "cola", unitId: "kg", perPiece: 0.01 }], steps: ["Corte"] };
  const [chaletProposal, houseProposal] = proposal.parts;
  const withPublished = {
    ...proposal,
    parts: [{ ...chaletProposal, published: { version: 3, sheet: publishedSheet } }, houseProposal],
  };
  const write = await openVillage(oldFormat, undefined, withPublished);
  await act(async () => {
    fireEvent.click(button("Converter para fichas de peça"));
  });
  const form = await screen.findByRole("form", { name: "Converter para fichas de peça" });
  const chaletPart = within(form).getByRole("group", { name: "Chalé · 3 por unidade" });
  const published = within(chaletPart).getByRole<HTMLInputElement>("radio", { name: "Ficha publicada V3 Corte" });
  expect(published.checked).toBe(true);
  expect(within(chaletPart).getByText("Usa a ficha publicada V3; nenhum rascunho desta peça é criado.")).toBeTruthy();
  expect(within(chaletPart).queryByRole("button", { name: "Adicionar insumo" })).toBeNull();
  fireEvent.click(within(chaletPart).getByRole("radio", { name: "Desta ficha Corte → Montagem 0,666667 min" }));
  expect(within(chaletPart).getByRole("button", { name: "Adicionar insumo" })).toBeTruthy();
  fireEvent.click(published);
  await act(async () => {
    fireEvent.click(within(form).getByRole("button", { name: "Criar rascunhos" }));
  });
  expect(write).toHaveBeenCalledWith("products/vila/conversion", "POST", {
    version: 2,
    parts: { casinha: { inputs: [], steps: [step("Corte")] } },
    direct: ["caixa", "cola"],
  });
});
