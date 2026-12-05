import React from "react";
import { fireEvent, screen, waitFor } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { PurchasesPage } from "../src/purchasing";
import { renderWithPlant } from "./support/renderWithPlant";

const material = { id: "mdf", name: "Placa", unitId: "un", unitCode: "PL", canReceive: true };

function api() {
  return vi.fn(async (path: string) => {
    if (path === "purchases/materials") return [material];
    if (path.startsWith("purchases/summary")) return { quantity: "10", amount: "240", last: "14", average: "12.5" };
    return { items: [], next: null };
  });
}

async function field(label: string, value: string) {
  fireEvent.change(await screen.findByLabelText(label, { exact: true }), { target: { value } });
}

const summaries = (fn: ReturnType<typeof api>) =>
  fn.mock.calls.map(([path]) => path).filter((path) => path.startsWith("purchases/summary"));

test("o resumo de compras espera a digitação do fornecedor, como a lista", async () => {
  const fn = api();
  renderWithPlant(<PurchasesPage />, { api: fn });
  await field("Material do resumo", "mdf");
  await field("Pesquisar fornecedor", " S");
  await field("Pesquisar fornecedor", " Se");
  await field("Pesquisar fornecedor", " Serr ");
  await waitFor(() => expect(summaries(fn)).toContain("purchases/summary?materialId=mdf&supplier=Serr"));
  expect(summaries(fn).filter((path) => !path.endsWith("supplier=") && !path.endsWith("supplier=Serr"))).toEqual([]);
});

test("o resumo de compras mostra último preço e custo médio em reais", async () => {
  renderWithPlant(<PurchasesPage />, { api: api() });
  await field("Material do resumo", "mdf");
  expect(await screen.findByText("Último preço: R$ 14,00 · Custo médio: R$ 12,50", { exact: false })).toBeTruthy();
});
