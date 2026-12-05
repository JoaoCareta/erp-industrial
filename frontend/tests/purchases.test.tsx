import React from "react";
import { cleanup, fireEvent, screen, waitFor } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { PurchasesPage } from "../packages/purchasing/src";
import { renderWithPlant } from "./support/renderWithPlant";

afterEach(() => {
  cleanup();
  sessionStorage.clear();
});

const material = { id: "mdf", name: "Placa", unitId: "un", unitCode: "PL", canReceive: true };
const purchase = (id: string, supplier: string) => ({
  id,
  materialId: "mdf",
  date: "2026-11-27",
  supplier,
  quantity: "10",
  amount: "140",
  reversed: false,
});

async function field(label: string, value: string) {
  fireEvent.change(await screen.findByLabelText(label, { exact: true }), { target: { value } });
}

test("a compra com resposta perdida é reenviada com a mesma chave e os mesmos dados", async () => {
  const puts: [string, unknown][] = [];
  const api = vi.fn(async (path: string, method?: string, body?: unknown) => {
    if (method === "PUT") {
      puts.push([path, body]);
      if (puts.length === 1) throw new Error("rede");
      return {};
    }
    return path === "purchases/materials" ? [material] : { items: [], next: null };
  });
  renderWithPlant(<PurchasesPage />, { api, actions: ["purchases.write"] });
  await field("Matéria-prima", "mdf|un");
  await field("Fornecedor", "Serraria");
  await field("Data da compra", "2026-11-27");
  await field("Quantidade comprada", "10");
  await field("Valor total (R$)", "140");
  fireEvent.click(await screen.findByRole("button", { name: "Registrar compra" }));
  expect(await screen.findByText(/Resultado pendente/)).toBeTruthy();
  fireEvent.click(await screen.findByRole("button", { name: "Reenviar registrar compra" }));
  expect(await screen.findByText("Registro confirmado.")).toBeTruthy();
  expect(puts).toHaveLength(2);
  expect(puts[1]).toEqual(puts[0]);
  expect(puts[0][1]).toEqual({
    materialId: "mdf",
    unitId: "un",
    supplier: "Serraria",
    date: "2026-11-27",
    quantity: "10",
    amount: "140",
  });
  expect(screen.getByRole("button", { name: "Registrar compra" })).toBeTruthy();
});

test("o histórico de compras anda para as mais antigas pelo cursor e volta às mais recentes", async () => {
  const api = vi.fn(async (path: string) => {
    if (path === "purchases/materials") return [material];
    if (path === "purchases?after=c1") return { items: [purchase("p2", "Serraria antiga")], next: null };
    return { items: [purchase("p1", "Serraria nova")], next: "c1" };
  });
  renderWithPlant(<PurchasesPage />, { api });
  expect(await screen.findByText(/Serraria nova/)).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Mais recentes" })).toBeNull();
  fireEvent.click(await screen.findByRole("button", { name: "Mais antigos" }));
  expect(await screen.findByText(/Serraria antiga/)).toBeTruthy();
  expect(screen.queryByText(/Serraria nova/)).toBeNull();
  expect(screen.queryByRole("button", { name: "Mais antigos" })).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Mais recentes" }));
  await waitFor(() => expect(screen.queryByText(/Serraria antiga/)).toBeNull());
  expect(screen.getByText(/Serraria nova/)).toBeTruthy();
});
