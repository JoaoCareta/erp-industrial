import React from "react";
import { act, fireEvent, screen } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { EngineeringPage } from "../packages/engineering/src";
import { ApiError } from "../packages/shared/src/api/http";
import type { Action } from "../packages/shared/src/session/PlantSession";
import { renderWithPlant } from "./support/renderWithPlant";

const item = (id: string, name: string, more: object = {}) => ({
  id,
  value: { code: id.toUpperCase(), name, active: true, ...more },
});
const village = item("vila", "Vila Natalina");
const wheel = item("roda", "Roda");
const painted = item("pintada", "Placa pintada", { unitId: "pl", isSubproduct: true });
const raw = item("mdf", "MDF", { unitId: "pl" });
const plate = item("pl", "Placa");
const input = { material: raw, unit: plate, category: plate };

/** As três fichas com a mesma exclusão: a opção de "Ficha de", o campo que escolhe o cadastro e a ficha publicada. */
const sheets = {
  products: {
    owner: village,
    label: "Produto pai",
    kind: "product",
    view: { product: village, sheet: { pieces: [], materials: [] }, parts: [], materials: [] },
  },
  parts: {
    owner: wheel,
    label: "Peça",
    kind: "part",
    view: {
      part: wheel,
      sheet: { inputs: [{ materialId: "mdf", unitId: "pl", perPiece: 1 }], steps: [{ name: "Corte" }] },
      materials: [input],
    },
  },
  subproducts: {
    owner: painted,
    label: "Subproduto",
    kind: "subproduct",
    view: {
      subproduct: painted,
      sheet: { materials: [{ materialId: "mdf", unitId: "pl", perUnit: 1 }], steps: [{ name: "Pintura" }] },
      materials: [input],
    },
  },
};
const all: Action[] = ["engineering.edit", "engineering.publish", "admin.open"];
const button = (name: string) => screen.getByRole("button", { name });
const click = (name: string) =>
  act(async () => {
    fireEvent.click(button(name));
  });

/** Abre a ficha de [path] com as [versions] publicadas; [refusal] é a recusa do servidor à exclusão. */
async function open(path: keyof typeof sheets, versions: number[], actions = all, refusal = "") {
  const { owner, label, kind, view } = sheets[path];
  const remove = vi.fn();
  let left = versions;
  const reads: Record<string, unknown> = {
    "catalog/product": [village],
    "catalog/part": [wheel],
    "catalog/material": [painted, raw],
    "catalog/unit": [plate],
  };
  const api = vi.fn(async (asked: string, method?: string) => {
    if (method === "DELETE") {
      remove(asked);
      if (refusal) throw new ApiError(409, refusal);
      left = left.filter((v) => !asked.endsWith("/" + v));
      for (const [path, items] of Object.entries(reads))
        reads[path] = (items as { id: string }[]).filter((i) => asked !== path + "/" + i.id);
      return undefined;
    }
    const base = path + "/" + owner.id;
    if (asked === base + "/versions") return left;
    if (asked === base + "/draft") return { draft: null };
    const version = left.find((v) => asked === base + "/versions/" + v);
    if (version) return { version, ...view };
    if (asked.endsWith("/preview")) return { materials: [], stageMinutes: {}, pending: [] };
    return reads[asked] ?? [];
  });
  renderWithPlant(<EngineeringPage />, { actions, api });
  await screen.findByRole("option", { name: "Vila Natalina" });
  fireEvent.change(screen.getByLabelText("Ficha de", { exact: true }), { target: { value: kind } });
  await act(async () => {
    fireEvent.change(screen.getByLabelText(label, { exact: true }), { target: { value: owner.id } });
  });
  return { remove };
}

test.each([
  ["products", "Ela sai da Engenharia, da Nova OS e de Custos, e não volta."],
  ["parts", "Os produtos já publicados e as OS já criadas com a V1 desta peça não mudam."],
  ["subproducts", "As OS já criadas com a V1 continuam abrindo normalmente."],
] as const)("%s: a versão em consulta sai depois de confirmar, e a ficha volta à atual", async (path, note) => {
  const { remove } = await open(path, [1, 2]);
  await click("Consultar V1");
  await click("Excluir V1");
  const name = sheets[path].owner.value.name;
  expect(screen.getByRole("dialog", { name: "Excluir a V1 de " + name + "?" }).textContent).toContain(note);
  await click("Manter versão");
  expect(remove).not.toHaveBeenCalled();
  await click("Excluir V1");
  await click("Excluir versão");
  expect(remove).toHaveBeenCalledExactlyOnceWith(path + "/" + sheets[path].owner.id + "/versions/1");
  expect(document.activeElement?.textContent).toBe("V1 excluída.");
  expect(screen.queryByRole("button", { name: "Consultar V1" })).toBeNull();
  expect(button("Consultar V2").getAttribute("aria-pressed")).toBe("true");
});

test.each(["products", "parts", "subproducts"] as const)(
  "%s: excluída a única versão, a ficha volta a ficar em branco para criar",
  async (path) => {
    await open(path, [1]);
    await click("Excluir V1");
    await click("Excluir versão");
    expect(screen.queryByRole("button", { name: /^Consultar V/ })).toBeNull();
    expect(button("Publicar ficha")).toBeTruthy();
    expect(document.activeElement?.textContent).toBe("V1 excluída.");
    expect(screen.getAllByText("V1 excluída.")).toHaveLength(1);
  },
);

test.each(["products", "parts"] as const)(
  "%s: a recusa do servidor fica ao lado da versão, que continua",
  async (path) => {
    await open(path, [1], all, "Esta é a única versão da ficha de RODA, usada em outras fichas.");
    await click("Excluir V1");
    await click("Excluir versão");
    const refusal = screen.getByText("Esta é a única versão da ficha de RODA, usada em outras fichas.");
    expect(refusal.closest(".field-refusal")).toBeTruthy();
    // O botão fica no fim da ficha, longe da frase: o foco a leva para a tela.
    expect(document.activeElement?.contains(refusal)).toBe(true);
    expect(button("Consultar V1").getAttribute("aria-pressed")).toBe("true");
  },
);

test.each([
  ["quem não é administrador", ["engineering.edit", "engineering.publish"]],
  ["o administrador que não edita fichas", ["admin.open"]],
] as [string, Action[]][])("%s não vê o botão de excluir versão", async (_who, actions) => {
  await open("products", [1], actions);
  expect(button("Consultar V1")).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Excluir V1" })).toBeNull();
});

test("com a ficha em edição, a versão não pode ser excluída", async () => {
  await open("products", [1]);
  await click("Editar composição");
  expect(screen.queryByRole("button", { name: "Excluir V1" })).toBeNull();
});

test.each([
  ["products", "product", "Vila Natalina", "Produto pai"],
  ["parts", "part", "Roda", "Peça"],
] as const)("%s: o cadastro excluído com a ficha aberta leva a ficha junto", async (path, kind, name, label) => {
  const { remove } = await open(path, [1]);
  await click("Cadastros");
  fireEvent.change(screen.getByLabelText("Tipo"), { target: { value: kind } });
  await click(sheets[path].owner.value.code + " · " + name);
  await click("Excluir cadastro");
  const dialog = screen.getByRole("dialog", { name: "Excluir cadastro?" });
  expect(dialog.textContent).toContain("será excluído de vez, com as versões e os rascunhos da ficha dele. Para só");
  await click("Excluir");
  expect(remove).toHaveBeenCalledExactlyOnceWith("catalog/" + kind + "/" + sheets[path].owner.id);
  expect(screen.queryByRole("button", { name: "Consultar V1" })).toBeNull();
  expect(screen.getByLabelText<HTMLSelectElement>(label, { exact: true }).value).toBe("");
});
