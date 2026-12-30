import React from "react";
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { AppShell as Workspace } from "../packages/app/src/AppShell";
import { settled } from "./support/settled";

const offer = {
  productId: "produto",
  channelId: "ml",
  channel: "Mercado Livre",
  unitPrice: "53.00",
  referencePrice: "60.00",
};
vi.mock("../packages/costs/src", async (original) => ({
  ...(await original<typeof import("../packages/costs/src")>()),
  PriceSimulation: ({
    canManage,
    onPrepareSale,
  }: {
    canManage: boolean;
    onPrepareSale?: (value: typeof offer) => void;
  }) => (
    <>
      {canManage && <span>Editor habilitado</span>}
      {onPrepareSale && <button onClick={() => onPrepareSale(offer)}>Preparar negociação</button>}
    </>
  ),
}));
vi.mock("../packages/sales/src", () => ({
  SalesPage: ({ initialDraft }: { initialDraft?: typeof offer }) => (
    <output>{initialDraft ? JSON.stringify(initialDraft) : "Venda em branco"}</output>
  ),
}));

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  localStorage.clear();
});

async function openCosts(actions: string[]) {
  const context = {
    accountId: "user",
    units: [
      {
        id: "fabrica",
        name: "Fábrica",
        groupName: "Grupo",
        actions: ["costs.read", ...actions],
        sectors: [{ id: "corte", name: "Corte" }],
      },
    ],
  };
  vi.stubGlobal(
    "fetch",
    vi.fn(async () => Response.json(context)),
  );
  render(<Workspace token={async () => "test"} logout={() => {}} />);
  fireEvent.click(await screen.findByRole("button", { name: "Custos e preços" }));
}

test("leva a negociação a Vendas uma vez e mantém a edição sujeita à concessão da unidade", async () => {
  await openCosts(["costs.write", "sales.read", "sales.write"]);
  expect(await screen.findByText("Editor habilitado")).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Preparar negociação" }));
  expect(await screen.findByText(JSON.stringify(offer))).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Pessoas do setor" }));
  fireEvent.click(screen.getByRole("button", { name: "Vendas" }));
  expect(await screen.findByText("Venda em branco")).toBeTruthy();
  await settled();
});

test("consulta de custos ou de vendas sozinha não libera gravações", async () => {
  await openCosts(["sales.read"]);
  expect(screen.queryByRole("button", { name: "Preparar negociação" })).toBeNull();
  expect(screen.queryByText("Editor habilitado")).toBeNull();
  await settled();
});
