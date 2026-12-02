import React from "react";
import { fireEvent, screen, waitFor } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { SalesPage } from "../src/sales";
import { renderWithPlant } from "./support/renderWithPlant";

const seller = ["sales.write"];
const shipper = ["sales.write", "stock.write"];

test("abre a expedição apontada pela Gestão quando uma venda tem duas saídas", async () => {
  const sale = {
    id: "sale",
    date: "2026-11-23",
    productId: "p",
    channel: "Loja",
    quantity: 10,
    total: "400",
    unitPrice: "40",
    shipped: 10,
    status: "shipped",
  };
  const dispatches = [
    { id: "first", date: "2026-11-24", quantity: 4, adjusted: 0, inspected: 0 },
    { id: "second", date: "2026-11-25", quantity: 6, adjusted: 2, inspected: 0 },
  ];
  const api = vi.fn(async (path: string) => {
    if (path === "sales") return [sale];
    if (path === "sales/products")
      return [{ productId: "p", name: "Vila", balance: { physical: 0, reserved: 0, available: 0 } }];
    return dispatches;
  });
  renderWithPlant(<SalesPage saleId="sale" dispatchId="second" />, { api });
  expect((await screen.findByRole("combobox", { name: "Expedição" })) as HTMLSelectElement).toHaveProperty(
    "value",
    "second",
  );
  expect(screen.getByText("6 expedidos · 2 estornados · 0 inspecionados")).toBeTruthy();
});

test("registra uma venda e consulta o total no histórico", async () => {
  const balance = { opening: 0, produced: 30, sold: 0, available: 30 };
  const productId = crypto.randomUUID();
  let rows: object[] = [];
  const api = vi.fn(async (path: string, method?: string, data?: unknown) => {
    if (path === "sales/products") return [{ productId, name: "Vila", balance }];
    if (method === "PUT") {
      rows = [{ ...(data as object), id: "v1", total: "125.00" }];
      return rows[0];
    }
    return rows;
  });
  renderWithPlant(<SalesPage />, { api, actions: seller });
  await screen.findByRole("option", { name: "Vila" });
  for (const [label, value] of [
    ["Produto", productId],
    ["Canal", "Loja"],
    ["Quantidade", "10"],
    ["Preço unitário (R$)", "12.50"],
    ["Data", "2026-11-27"],
  ]) {
    fireEvent.change(screen.getByLabelText(label, { exact: true }), { target: { value } });
  }
  fireEvent.click(screen.getByRole("button", { name: "Registrar venda" }));
  await waitFor(() => expect(rows).toHaveLength(1));
  expect(await screen.findByText("125,00", { exact: false })).toBeTruthy();
});

test("seleciona a venda, expede e registra estorno e inspeção independentes", async () => {
  const row = {
    id: "sale",
    productId: "p",
    date: "2026-11-23",
    quantity: 10,
    unitPrice: "40.00",
    total: "400.00",
    channel: "Loja",
    status: "confirmed",
    shipped: 0,
    adjusted: 0,
    inspected: 0,
  };
  const shipping = { id: "ship", date: "2026-11-24", quantity: 10, adjusted: 0, inspected: 0 };
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") {
      if (path.includes("adjustments")) shipping.adjusted = 2;
      else if (path.includes("inspections")) shipping.inspected = 10;
      else {
        row.shipped = 10;
        row.status = "shipped";
      }
      return row;
    }
    if (path === "sales/products")
      return [{ productId: "p", name: "Kit", balance: { physical: 30, reserved: 10, available: 20 } }];
    if (path === "sales") return [row];
    return row.shipped ? [shipping] : [];
  });
  renderWithPlant(<SalesPage saleId="sale" />, { api, actions: shipper });
  async function enter(values: Record<string, string>, button: string) {
    for (const [label, value] of Object.entries(values))
      fireEvent.change(await screen.findByLabelText(label, { exact: true }), { target: { value } });
    fireEvent.submit((await screen.findByRole("button", { name: button, hidden: true })).closest("form")!);
  }
  await enter({ "Data da expedição": "2026-11-24", "Kits a expedir": "10" }, "Registrar expedição");
  await enter(
    { "Data do estorno": "2026-11-26", "Kits estornados": "2", "Motivo do estorno": "Ajuste" },
    "Reconhecer estorno",
  );
  await screen.findByText(/2 estornados/);
  await enter(
    { "Data da inspeção": "2026-11-27", Aproveitáveis: "8", Avariados: "2", "Motivo da inspeção": "Devolução" },
    "Registrar inspeção",
  );
  await waitFor(() =>
    expect(api).toHaveBeenCalledWith(expect.stringContaining("sales/sale/dispatches/ship/inspections/"), "PUT", {
      date: "2026-11-27",
      good: 8,
      damaged: 2,
      reason: "Devolução",
    }),
  );
});

test("cancela uma reserva, recupera a leitura de expedições e explica o histórico legado", async () => {
  const row = {
    id: "c",
    date: "2026-11-23",
    productId: "p",
    channel: "Loja",
    quantity: 2,
    total: "20",
    unitPrice: "10",
    shipped: 0,
    status: "confirmed",
  };
  let fail = true;
  const api = vi.fn(async (path: string, method?: string) => {
    if (path === "sales/products")
      return [{ productId: "p", name: "Kit", balance: { opening: 5, physical: 5, reserved: 2, available: 3 } }];
    if (path === "sales") return [row, { ...row, id: "old", channel: "Balcão antigo", status: "legacy" }];
    if (method === "PUT") {
      row.status = "cancelled";
      return row;
    }
    if (fail) {
      fail = false;
      throw Error("Offline");
    }
    return [];
  });
  renderWithPlant(<SalesPage />, { api, actions: seller });
  fireEvent.click(await screen.findByRole("button", { name: /· Loja ·/ }));
  fireEvent.click(await screen.findByRole("button", { name: "Tentar novamente" }));
  fireEvent.change(await screen.findByLabelText("Data do cancelamento"), { target: { value: "2026-11-24" } });
  fireEvent.submit(
    (await screen.findByRole("button", { name: "Confirmar cancelamento", hidden: true })).closest("form")!,
  );
  expect(await screen.findByRole("heading", { name: /Cancelada/ })).toBeTruthy();
  fireEvent.click(await screen.findByRole("button", { name: /Balcão antigo/ }));
  expect(await screen.findByText(/data de expedição não foi informada/)).toBeTruthy();
});
