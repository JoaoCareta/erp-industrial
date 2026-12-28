import React from "react";
import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { AppShell as Workspace } from "../packages/app/src/AppShell";
import { OutsourcingPage } from "../packages/outsourcing/src";
import { PurchasesPage } from "../packages/purchasing/src";
import { renderWithPlant } from "./support/renderWithPlant";
import { OPEN_LOTS_PATH, withoutPartners } from "./support/withoutPartners";
import { settled } from "./support/settled";
import { field } from "./support/field";

// Os casos de vendas e custos com campos ocultos estão em channel-visibility.test.tsx.
afterEach(cleanup);

test.each([
  [
    [
      "stock.open",
      "stock.read",
      "purchases.open",
      "purchases.read",
      "costs.open",
      "costs.read",
      "sales.open",
      "sales.read",
      "outsourcing.open",
      "outsourcing.read",
    ],
    "Nenhum módulo liberado",
  ],
  [["outsourcing.open", "outsourcing.read", "outsourcing.unit", "outsourcing.write"], "Terceiros"],
])("a navegação usa as ações de leitura e escrita válidas para a unidade", async (actions, heading) => {
  const paths: string[] = [];
  const fetch = vi.fn(async (path: string) => {
    paths.push(path);
    if (path.endsWith("/me/context"))
      return Response.json({
        accountId: "p",
        units: [{ id: "f", groupName: "Grupo", name: "Fábrica", actions, managed: true, sectors: [] }],
      });
    return Response.json(path.endsWith("/" + OPEN_LOTS_PATH) ? { items: [], next: null } : []);
  });
  vi.stubGlobal("fetch", fetch);
  try {
    render(<Workspace token={async () => "access"} logout={() => {}} />);
    await screen.findByRole("heading", { name: heading });
    if (heading === "Terceiros") await screen.findByText("Nenhum lote em aberto.");
    const reads = ["/partners", ""].map((route) => "/api/units/f/outsourcing" + route);
    expect(paths.filter((p) => p !== "/api/me/context").map((p) => p.split("?")[0])).toEqual(
      heading === "Terceiros" ? reads : [],
    );
    expect(screen.queryByText("Nova remessa")).toBeNull();
    expect(screen.queryByRole("button", { name: "Permissões" })).toBeNull();
  } finally {
    vi.unstubAllGlobals();
  }
  await settled();
});

function reading(values: Record<string, unknown>) {
  return vi.fn(async (path: string) => values[path]);
}

test("compras exibe fornecedores, materiais e quantidades quando o gasto está oculto", async () => {
  const page = {
    items: [{ id: "c", materialId: "m", date: "2026-12-01", supplier: "Metal", quantity: "12", reversed: false }],
    next: null,
  };
  const api = reading({
    "purchases/materials": [{ id: "m", name: "Chapa", unitId: "u", unitCode: "UN", canReceive: true }],
    purchases: page,
    "purchases?materialId=m": page,
    "purchases/summary?materialId=m&supplier=": { quantity: "12", amount: null, average: null, last: null },
  });
  renderWithPlant(<PurchasesPage />, { api });
  await field("Material", "m");
  await screen.findByText("Quantidade: 12 UN");
  // Sem os valores, as colunas deles não aparecem vazias.
  expect(await screen.findByRole("row", { name: "01/12/2026 Metal Chapa 12 UN Válida" })).toBeTruthy();
  expect(screen.queryByText(/R\$|Gasto|Último preço|Total|Preço por unidade/)).toBeNull();
});

const hiddenLot = {
  id: "l",
  lotNumber: 4,
  number: 1,
  piece: "Kit",
  partner: "Oficina",
  date: "2026-12-01",
  contractUnit: "kit",
  releaseOnCompletion: true,
  deliveries: [],
  supplements: [],
  unitPrice: null,
  serviceOnReturned: null,
};

test("remessa sem valores conserva lotes e histórico físico", async () => {
  const lot = { ...hiddenLot, quantity: 20, delivered: 5, pending: 15, withPartner: 15, releasedOn: null };
  renderWithPlant(<OutsourcingPage lotId="l" />, {
    api: withoutPartners(reading({ [OPEN_LOTS_PATH]: { items: [lot], next: null }, "outsourcing/summary": [] })),
  });
  await screen.findByRole("heading", { name: "Entregas recebidas" });
  expect(screen.queryByText(/R\$|Enviado por/)).toBeNull();
});

/** Achado 18 do manual: o lote diz quem o mandou, para quem vê os nomes. */
test("o lote de terceiro diz quem o mandou", async () => {
  const sent = { quantity: 20, delivered: 5, pending: 15, withPartner: 15, releasedOn: null };
  const lot = { ...hiddenLot, ...sent, actorName: "Expedidora" };
  renderWithPlant(<OutsourcingPage lotId="l" />, {
    api: withoutPartners(reading({ [OPEN_LOTS_PATH]: { items: [lot], next: null }, "outsourcing/summary": [] })),
  });
  expect(await screen.findByText("Enviado por Expedidora")).toBeTruthy();
});

test("lote liberado mantém a data de liberação com preço oculto", async () => {
  const lot = { ...hiddenLot, quantity: 2, delivered: 2, pending: 0, withPartner: 0, releasedOn: "2026-12-02" };
  renderWithPlant(<OutsourcingPage lotId="l" />, {
    api: withoutPartners(reading({ [OPEN_LOTS_PATH]: { items: [lot], next: null }, "outsourcing/summary": [] })),
  });
  await screen.findByText("Serviço liberado em 02/12/2026");
  expect(screen.queryByText(/R\$/)).toBeNull();
});
