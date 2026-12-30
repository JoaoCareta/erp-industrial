import React from "react";
import { act, fireEvent, screen } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { EngineeringPage } from "../packages/engineering/src";
import { toJson } from "../packages/shared/src/api/http";
import { pickSheet } from "./support/pickSheet";
import { renderWithPlant } from "./support/renderWithPlant";
import type { Action } from "../packages/shared/src/session/PlantSession";
import { settled } from "./support/settled";

const product = { id: "kit", value: { code: "KIT", name: "Kit", active: true } };
const material = { id: "mdf", value: { code: "MDF", name: "Madeira", active: true, unitId: "pl" } };
const unit = { id: "pl", value: { code: "PL", name: "Placa", active: true } };
const published = { pieces: [], materials: [{ materialId: "mdf", quantity: 2, unitId: "pl" }] };
const saved = {
  id: "d1",
  revision: 2,
  sheet: { pieces: [], materials: [{ materialId: "mdf", quantity: 5, unitId: "pl" }] },
};
const SAVED_AT = "2026-12-16T00:40:00Z";
const button = (name: string) => screen.getByRole("button", { name });

/** Abre a ficha do Kit com a V1 publicada e o rascunho [draft] guardado no servidor; a leitura [failing] falha até `recover`. */
async function openProduct(
  draft: unknown,
  actions: Action[] = ["engineering.edit", "engineering.publish"],
  failing = "",
) {
  const write = vi.fn();
  let open = draft;
  let broken = failing;
  const reads: Record<string, unknown> = {
    "catalog/product": [product],
    "catalog/material": [material],
    "catalog/unit": [unit],
    "products/kit/versions": [1],
    "products/kit/versions/1": { version: 1, product, sheet: published, parts: [], materials: [{ material, unit }] },
    "products/kit/drafts/d1/preview": { materials: [], stageMinutes: {}, pending: [] },
    "products/kit/versions/1/preview": { materials: [], stageMinutes: {}, pending: [] },
  };
  const api = vi.fn(async (path: string, method?: string, data?: unknown) => {
    if (method === "DELETE") open = null;
    if (method && method !== "GET") {
      write(path, method, data === undefined ? undefined : JSON.parse(toJson(data)));
      return { id: "d1", revision: 3 };
    }
    if (path === broken) throw Error("Operação indisponível.");
    return path === "products/kit/draft" ? { draft: open, savedAt: open && SAVED_AT } : (reads[path] ?? []);
  });
  renderWithPlant(<EngineeringPage />, { actions, api });
  await pickSheet("Produto", "KIT · Kit");
  return { write, api, recover: () => (broken = "") };
}

test("o rascunho salvo volta depois de recarregar e continua na mesma revisão", async () => {
  const { write } = await openProduct(saved);
  fireEvent.click(button("Retomar rascunho"));
  expect(screen.getByDisplayValue("5")).toBeTruthy();
  fireEvent.change(screen.getByLabelText("Quantidade por unidade", { exact: true }), { target: { value: "6" } });
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write).toHaveBeenCalledWith("products/kit/drafts/d1", "PUT", {
    revision: 2,
    sheet: { pieces: [], materials: [{ materialId: "mdf", quantity: 6, unitId: "pl" }], productSteps: [] },
  });
});

test("retomar o rascunho do produto avisa de quando ele é e o que já veio preenchido", async () => {
  const route = { ...saved.sheet, productSteps: [{ name: "Limpeza", sectorId: null, parameters: [] }] };
  await openProduct({ ...saved, sheet: route });
  const notice = () => screen.queryByRole("note", { name: "Rascunho salvo" });
  expect(notice()).toBeNull();
  fireEvent.click(button("Retomar rascunho"));
  expect(notice()?.textContent).toContain("rascunho salvo em 15/12/2026, 21:40");
  expect([...(notice()?.querySelectorAll("li") ?? [])].map((block) => block.textContent)).toEqual([
    "Itens diretos: Madeira",
    "Etapas do produto: Limpeza",
  ]);
  fireEvent.change(screen.getByLabelText("Quantidade por unidade", { exact: true }), { target: { value: "6" } });
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(notice()).toBeNull();
});

test("o rascunho esquecido pode ser excluído depois de confirmar", async () => {
  const { write } = await openProduct(saved);
  fireEvent.click(button("Excluir rascunho"));
  fireEvent.click(screen.getByRole("button", { name: "Manter rascunho" }));
  expect(write).not.toHaveBeenCalled();
  fireEvent.click(button("Excluir rascunho"));
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name: "Excluir" }));
  });
  expect(write).toHaveBeenCalledWith("products/kit/drafts/d1?revision=2", "DELETE", undefined);
  expect(await screen.findByRole("button", { name: "Editar composição" })).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Excluir rascunho" })).toBeNull();
});

test("quem não edita fichas não consulta o rascunho", async () => {
  const { api } = await openProduct(saved, []);
  expect(api.mock.calls.map(([path]) => path)).not.toContain("products/kit/draft");
  expect(screen.queryByRole("button", { name: "Retomar rascunho" })).toBeNull();
});

/**
 * ADR 0016: o rascunho gravado com mais casas que o campo (antigo, ou o do produto que a conversão cria com os itens diretos
 * da versão) abre arredondado e, publicado sem mexer, grava antes o arredondado que a tela mostra. A quantidade de material
 * tem quatro casas (ADR 0018).
 */
test("o rascunho com mais de duas casas retomado e publicado grava antes o valor arredondado", async () => {
  const precise = {
    ...saved,
    sheet: { pieces: [], materials: [{ materialId: "mdf", quantity: 0.133333, unitId: "pl" }] },
  };
  const { write } = await openProduct(precise);
  fireEvent.click(button("Retomar rascunho"));
  expect(screen.getByDisplayValue("0,1333")).toBeTruthy();
  await act(async () => {
    fireEvent.click(button("Publicar ficha"));
  });
  expect(write.mock.calls).toEqual([
    [
      "products/kit/drafts/d1",
      "PUT",
      {
        revision: 2,
        sheet: { pieces: [], materials: [{ materialId: "mdf", quantity: 0.1333, unitId: "pl" }], productSteps: [] },
      },
    ],
    ["products/kit/drafts/d1/publication", "POST", { revision: 3 }],
  ]);
});

test("o rascunho já com duas casas retomado e publicado não grava de novo", async () => {
  const { write } = await openProduct(saved);
  fireEvent.click(button("Retomar rascunho"));
  await act(async () => {
    fireEvent.click(button("Publicar ficha"));
  });
  expect(write.mock.calls).toEqual([["products/kit/drafts/d1/publication", "POST", { revision: 2 }]]);
});

/** ADR 0018: 0,0037 GL de tinta por kit abre com as quatro casas e publica sem gravar o rascunho de novo. */
test("o rascunho com a quantidade de material em quatro casas retomado e publicado não grava de novo", async () => {
  const { write } = await openProduct({
    ...saved,
    sheet: { pieces: [], materials: [{ materialId: "mdf", quantity: 0.0037, unitId: "pl" }] },
  });
  fireEvent.click(button("Retomar rascunho"));
  expect(screen.getByDisplayValue("0,0037")).toBeTruthy();
  await act(async () => {
    fireEvent.click(button("Publicar ficha"));
  });
  expect(write.mock.calls).toEqual([["products/kit/drafts/d1/publication", "POST", { revision: 2 }]]);
});

test("a quantidade digitada na ficha corta a 5ª casa enquanto se digita e mostra a vírgula", async () => {
  await openProduct({ ...saved, sheet: { pieces: [], materials: [{ materialId: "mdf", quantity: 1, unitId: "pl" }] } });
  fireEvent.click(button("Retomar rascunho"));
  const quantity = screen.getByDisplayValue<HTMLInputElement>("1");
  // ADR 0018: a quantidade de material tem quatro casas; a cortada passou a ser a 5ª.
  fireEvent.change(quantity, { target: { value: "1.55555" } });
  expect(quantity.value).toBe("1,5555");
  await settled();
});

test.each(["versions", "versions/1", "draft"])(
  "a ficha que não abriu inteira (%s) diz e oferece nova tentativa, sem deixar editar por cima do rascunho",
  async (read) => {
    const { recover } = await openProduct(saved, undefined, "products/kit/" + read);
    expect(screen.getByText("Não foi possível abrir a ficha.")).toBeTruthy();
    expect(screen.queryByRole("button", { name: "Editar composição" })).toBeNull();
    recover();
    await act(async () => {
      fireEvent.click(button("Tentar novamente"));
    });
    expect(screen.queryByText("Não foi possível abrir a ficha.")).toBeNull();
    fireEvent.click(button("Retomar rascunho"));
    expect(screen.getByDisplayValue("5")).toBeTruthy();
  },
);
