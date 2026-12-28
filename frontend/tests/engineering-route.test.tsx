import React from "react";
import { act, fireEvent, screen } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { EngineeringPage } from "../packages/engineering/src";
import { renderWithPlant } from "./support/renderWithPlant";

const item = (id: string, name: string, more: object = {}) => ({
  id,
  value: { code: id.toUpperCase(), name, active: true, ...more },
});
const vila = item("vila", "Vila");
const ninja = item("ninja", "Kit ninja", { isBundle: true });
const tinta = item("tinta", "Tinta pronta", { isIntermediateProduct: true, unitId: "un" });
const casa = item("casa", "Casinha");
const antiga = item("antiga", "Peça antiga", { active: false });
const nova = item("nova", "Peça sem ficha");
const sheet = { pieces: [], materials: [], inputs: [], steps: [], productSteps: [] };
const reads: Record<string, unknown> = {
  "catalog/product": [vila, ninja],
  "catalog/material": [tinta],
  "catalog/part": [casa, antiga, nova],
  "catalog/unit": [item("un", "Unidade")],
  "products/vila/versions": [1, 2],
  "products/vila/versions/2": { version: 2, product: vila, sheet, parts: [], materials: [] },
  "products/ninja/versions": [1],
  "products/ninja/versions/1": { version: 1, product: ninja, sheet, parts: [], materials: [] },
  "intermediate-products/tinta/versions": [1],
  "intermediate-products/tinta/versions/1": { version: 1, intermediateProduct: tinta, sheet, materials: [] },
  "parts/casa/versions": [3],
  "parts/casa/versions/3": { version: 3, part: casa, sheet, materials: [] },
};

async function open(props: React.ComponentProps<typeof EngineeringPage>) {
  const api = vi.fn(async (path: string) => {
    if (path.endsWith("/draft")) return { draft: null };
    if (path.endsWith("/preview")) return { materials: [], stageMinutes: {}, pending: [] };
    return reads[path] ?? [];
  });
  renderWithPlant(<EngineeringPage {...props} />, { api, actions: ["engineering.edit"] });
  await act(async () => {});
  return api;
}
const selected = () => screen.getByRole("tab", { selected: true }).textContent;

test.each([
  ["product", "vila", "Produto", "Vila · V2"],
  ["bundle", "ninja", "Kit", "Kit ninja · V1"],
  ["intermediateProduct", "tinta", "Produto intermediário", "Tinta pronta · V1"],
  ["part", "casa", "Peça", "Casinha · V3"],
  ["part", "nova", "Peça", "Composição da peça"],
] as const)(
  "o endereço com a ficha %s %s abre na aba dela, com o foco no título",
  async (sheet, itemId, tab, title) => {
    await open({ sheet, itemId });
    expect(selected()).toBe(tab);
    expect(document.activeElement).toBe(screen.getByRole("heading", { name: title }));
  },
);

test.each([
  ["não existe", "sumida"],
  ["não está ativo", "antiga"],
])("o endereço com o item que %s abre só a aba, sem erro", async (_, itemId) => {
  const api = await open({ sheet: "part", itemId });
  expect(selected()).toBe("Peça");
  expect(screen.getByRole<HTMLInputElement>("combobox", { name: "Peça" }).value).toBe("");
  expect(screen.queryByRole("heading", { level: 3 })).toBeNull();
  expect(screen.queryByRole("alert")).toBeNull();
  expect(api.mock.calls.filter(([path]) => path.startsWith("parts/"))).toEqual([]);
});

test("a ficha do endereço abre uma vez só: trocar de aba e voltar deixa a busca vazia", async () => {
  await open({ sheet: "part", itemId: "casa" });
  fireEvent.click(screen.getByRole("tab", { name: "Kit" }));
  fireEvent.click(screen.getByRole("tab", { name: "Peça" }));
  await act(async () => {});
  expect(screen.getByRole<HTMLInputElement>("combobox", { name: "Peça" }).value).toBe("");
  expect(screen.queryByRole("heading", { level: 3 })).toBeNull();
});
