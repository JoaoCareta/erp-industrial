import React from "react";
import { act, fireEvent, screen, within } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { EngineeringPage } from "../packages/engineering/src";
import { toJson } from "../packages/shared/src/api/http";
import { pickSheet } from "./support/pickSheet";
import { renderWithPlant } from "./support/renderWithPlant";

/** Kit de produtos (ADR 0028): o Kit Ninja leva Bandanas e Shurikens, a caixa e a etapa Embalagem. */
const ninja = { id: "ninja", value: { code: "KN", name: "Kit Ninja", active: true, isBundle: true } };
const bandana = { id: "bandana", value: { code: "BAN", name: "Bandana", active: true } };
const shuriken = { id: "shuriken", value: { code: "SHU", name: "Shuriken", active: true } };
const carton = { id: "cx", value: { code: "CX", name: "Caixa", active: true, unitId: "un" } };
const unit = { id: "un", value: { code: "UN", name: "Unidade", active: true } };
const packing = { name: "Embalagem", sectorId: "montagem", parameters: [] };
const button = (name: string) => screen.getByRole("button", { name });

const line = (
  name: string,
  quantity: string,
  unitCode: string | null,
  unitCost: string | null,
  amount: string | null,
) => ({
  materialId: name,
  code: name,
  name,
  unitCode,
  quantity,
  unitCost,
  amount,
});

/** Abre a Ficha de Kit do Kit Ninja; [reads] completa as leituras do servidor. */
async function openBundle(more: Record<string, unknown> = {}) {
  const write = vi.fn();
  const reads: Record<string, unknown> = {
    "catalog/product": [ninja, bandana, shuriken],
    "catalog/material": [carton],
    "catalog/unit": [unit],
    "catalog/part": [],
    "route-steps": [{ id: "montagem", name: "Montagem", parameters: [] }],
    "products/ninja/versions": [],
    "products/ninja/drafts/draft/preview": { materials: [], stageMinutes: {}, pending: [] },
    ...more,
  };
  renderWithPlant(<EngineeringPage />, {
    actions: ["engineering.edit", "engineering.publish", "costs.read"],
    api: async <T,>(path: string, method?: string, data?: unknown) => {
      if (method && method !== "GET") {
        write(path, method, JSON.parse(toJson(data)));
        return { id: "draft", revision: 1 } as T;
      }
      return (reads[path] ?? []) as T;
    },
  });
  fireEvent.click(await screen.findByRole("tab", { name: "Kit" }));
  fireEvent.change(screen.getByRole("combobox", { name: "Kit" }), { target: { value: "Bandana" } });
  expect(screen.getByText("Nenhum item encontrado")).toBeTruthy();
  await pickSheet("Kit", "KN · Kit Ninja");
  return write;
}

test("a ficha do kit leva produtos acabados por unidade, itens diretos e o roteiro do kit", async () => {
  const write = await openBundle();
  const first = within(screen.getByRole("group", { name: "Produto 1" }));
  expect(first.getByLabelText<HTMLSelectElement>("Tipo de item").value).toBe("product");
  expect(first.getAllByRole("option").map((o) => o.textContent)).toEqual(["Produto", "Item direto"]);
  fireEvent.change(first.getByLabelText("Produto do kit"), { target: { value: "·" } });
  const offered = first.getAllByRole("button").map((b) => b.textContent);
  expect(offered).toEqual(expect.arrayContaining(["BAN · Bandana", "SHU · Shuriken"]));
  expect(offered).not.toContain("KN · Kit Ninja");
  fireEvent.click(first.getByRole("button", { name: "SHU · Shuriken" }));
  fireEvent.change(first.getByLabelText("Quantidade por unidade"), { target: { value: "2" } });
  fireEvent.click(button("Adicionar item"));
  const second = within(screen.getByRole("group", { name: "Produto 2" }));
  fireEvent.change(second.getByLabelText("Tipo de item"), { target: { value: "material" } });
  const direct = within(screen.getByRole("group", { name: "Item direto 1" }));
  fireEvent.change(direct.getByLabelText("Item direto"), { target: { value: "cx" } });
  fireEvent.click(direct.getByRole("button", { name: "CX · Caixa" }));
  expect(screen.getByRole("group", { name: "Roteiro do kit" })).toBeTruthy();
  await act(async () => {
    fireEvent.click(button("Salvar rascunho"));
  });
  expect(write).toHaveBeenCalledWith("products/ninja/drafts", "POST", {
    pieces: [],
    materials: [{ materialId: "cx", quantity: 1, unitId: "un" }],
    productSteps: [],
    bundleLines: [{ productId: "shuriken", quantity: 2 }],
  });
});

test("a versão publicada do kit mostra os produtos e o custo deles, com a ficha que falta", async () => {
  const cost = {
    version: 1,
    inputs: [
      line("Bandana", "1", null, "4.00", "4.00"),
      line("Shuriken", "2", null, null, null),
      line("Caixa", "1", "UN", "1.50", "1.50"),
    ],
    stages: [{ name: "Embalagem", minutes: "2", rate: "60.00", amount: "2.00" }],
    products: null,
    materials: "1.50",
    labor: "2.00",
    total: null,
    missing: [{ gap: "sheet", name: "Shuriken" }],
  };
  await openBundle({
    "products/ninja/versions": [1],
    "products/ninja/versions/1": {
      version: 1,
      product: ninja,
      sheet: {
        pieces: [],
        materials: [{ materialId: "cx", quantity: 1, unitId: "un" }],
        productSteps: [packing],
        bundleLines: [
          { productId: "bandana", quantity: 1 },
          { productId: "shuriken", quantity: 2 },
        ],
      },
      parts: [],
      bundled: [bandana, shuriken],
      materials: [{ material: carton, unit }],
    },
    "products/ninja/versions/1/preview": { materials: [], stageMinutes: {}, pending: [] },
    "costs/items/ninja?method=average": { cost },
  });
  const sheet = screen.getByRole("article");
  expect(within(sheet).getByRole("row", { name: "Bandana 1" })).toBeTruthy();
  expect(within(sheet).getByRole("row", { name: "Shuriken 2" })).toBeTruthy();
  expect(within(sheet).getByText("Roteiro do kit · Embalagem")).toBeTruthy();
  expect(await screen.findByRole("region", { name: "Materiais do kit (calculado)" })).toBeTruthy();
  const kit = within(await screen.findByRole("region", { name: "Custo do kit" }));
  expect(kit.getByText("Produtos").nextSibling?.textContent).toBe("Indeterminado");
  expect(kit.getByRole("alert").textContent).toBe("Custo indeterminado: falta a ficha publicada de Shuriken.");
});
