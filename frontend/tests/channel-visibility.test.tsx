import React from "react";
import { fireEvent, screen } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { PriceSimulation } from "../packages/costs/src";
import { SalesPage } from "../packages/sales/src";
import { renderWithPlant } from "./support/renderWithPlant";

function reading(values: Record<string, unknown>) {
  return vi.fn(async (path: string) => values[path]);
}

test("vendas preserva quantidade e expedição quando os preços foram ocultados", async () => {
  const sale = {
    id: "v",
    productId: "p",
    date: "2026-12-01",
    channel: "Loja",
    quantity: 2,
    status: "legacy",
    unitPrice: null,
    total: null,
  };
  const api = reading({
    "sales/products": [
      {
        productId: "p",
        name: "Kit",
        balance: { opening: 0, produced: 3, sold: 2, returned: 0, physical: 1, reserved: 0, available: 1 },
      },
    ],
    sales: { items: [sale], next: null },
    "sales/v": sale,
  });
  renderWithPlant(<SalesPage />, { api });
  fireEvent.click(await screen.findByRole("button", { name: /, Loja$/ }));
  expect(await screen.findByRole("heading", { name: "Kit · Venda histórica" })).toBeTruthy();
  // Sem os valores, as colunas deles não aparecem vazias.
  expect(screen.queryByText(/R\$|Preço unitário|Total/)).toBeNull();
});

test("preços liberados aparecem sem taxas, margens, custos ou resultado calculado", async () => {
  const fields = { prices: true, margin: false, costs: false };
  const product = { productId: "p", name: "Kit", version: 1, visibleFields: fields };
  const channel = {
    id: "c",
    name: "Loja",
    active: true,
    ref: 12000,
    visibleFields: fields,
    rates: { commission: null, tax: null, payment: null, fixed: null },
    fixedOverride: null,
  };
  const api = reading({
    "costs/products": [product],
    "costs/products/p/versions/1/stages": ["Corte"],
    "costs/channels?productId=p": [channel],
  });
  renderWithPlant(<PriceSimulation />, { api });
  await screen.findByRole("option", { name: "Kit · V1" });
  fireEvent.change(screen.getByLabelText("Produto e versão"), { target: { value: "p|1" } });
  await screen.findByText("Corte");
  fireEvent.click(screen.getByRole("tab", { name: "Preços por canal" }));
  await screen.findByText("R$ 120,00");
  expect(screen.queryByText(/Resultado estimado|Comissão|Calcular custo|Custo direto/)).toBeNull();
});

test("margens e comissão autorizadas não exibem preço, custo nem canais inativos", async () => {
  const fields = { prices: false, margin: true, costs: true };
  const product = { productId: "p", name: "Kit", version: 1, visibleFields: fields };
  const channel = {
    id: "c",
    name: "Canal A",
    active: true,
    ref: null,
    visibleFields: fields,
    rates: { commission: 725, tax: null, payment: null, fixed: 50 },
    fixedOverride: 75,
  };
  let routeFail = true;
  const api = vi.fn(async (path: string) => {
    if (path === "costs/products") return [product];
    if (path.endsWith("/stages")) {
      if (routeFail) {
        routeFail = false;
        throw Error();
      }
      return ["Corte"];
    }
    return [channel, { ...channel, id: "z", name: "Inativo", active: false }];
  });
  renderWithPlant(<PriceSimulation canSimulate={false} />, { api });
  await screen.findByRole("option", { name: "Kit · V1" });
  fireEvent.change(screen.getByLabelText("Produto e versão"), { target: { value: "p|1" } });
  await screen.findByText("Não foi possível carregar o roteiro.");
  fireEvent.click(screen.getByRole("button", { name: "Tentar novamente" }));
  await screen.findByText("Corte");
  fireEvent.click(screen.getByRole("tab", { name: "Preços por canal" }));
  await screen.findByText("7,25%");
  expect(screen.getByText("R$ 0,50")).toBeDefined();
  expect(screen.getByText("R$ 0,75")).toBeDefined();
  expect(screen.queryByText(/Preço de referência|Inativo|Calcular custo/)).toBeNull();
});

test("ao recarregar configurações com visibilidade parcial mostra a relação vazia dos canais ativos", async () => {
  const fields = { prices: true, margin: false, costs: true };
  const api = reading({
    "costs/products": [],
    "costs/channels": [{ id: "c", name: "Canal B", active: false, visibleFields: fields }],
  });
  renderWithPlant(<PriceSimulation canManage />, { api });
  fireEvent.click(screen.getByRole("button", { name: "Configurar canais" }));
  await screen.findByText("Nenhum canal ativo.");
  expect(screen.queryByRole("button", { name: "Editar Comissão" })).toBeNull();
});
