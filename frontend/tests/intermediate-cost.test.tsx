import React from "react";
import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { IntermediateCost } from "../packages/costs/src";
import type { Action } from "../packages/shared/src/session/PlantSession";
import { renderWithPlant } from "./support/renderWithPlant";

afterEach(cleanup);

const valuation = {
  estimateSource: "Ensaio",
  estimatedUnitCost: "0.03",
  provisionalValue: "0.00",
  received: 0,
  lost: 0,
  finalTotal: null,
  finalUnitCost: null,
  adjustment: "0.00",
  remainingQuantity: "0",
  remainingValue: "0.00",
  lossValue: "0.00",
  consumptions: [],
};

function show(actions: Action[], cost: object = valuation) {
  const api = vi.fn(async () => cost);
  renderWithPlant(<IntermediateCost orderId="os" unitCode="PL" canEstimate revision={0} />, { api, actions });
  return api;
}

async function field(label: string, value: string) {
  fireEvent.change(await screen.findByLabelText(label, { exact: true }), { target: { value } });
}

test("o administrador corrige a estimativa da OS aberta, com motivo", async () => {
  const api = show(["admin.open", "orders.close"]);
  fireEvent.click(await screen.findByText("Corrigir estimativa de custo"));
  await field("Custo correto por unidade (R$)", "0,05");
  await field("Origem da correção", "Ensaio refeito");
  await field("Motivo da correção", "Digitei 0,03");
  const button = await screen.findByRole("button", { name: "Corrigir estimativa", hidden: true });
  fireEvent.submit(button.closest("form") as HTMLFormElement);
  await waitFor(() =>
    expect(api).toHaveBeenCalledWith("costs/internal-orders/os/estimate/correction", "PUT", {
      unitCost: "0.05",
      source: "Ensaio refeito",
      reason: "Digitei 0,03",
    }),
  );
});

test("sem administração, ou com a OS encerrada, a correção da estimativa não aparece", async () => {
  show(["orders.close"]);
  expect(await screen.findByText("Origem da estimativa")).toBeTruthy();
  expect(screen.queryByText(/Corrigir estimativa/)).toBeNull();
  cleanup();
  show(["admin.open", "orders.close"], { ...valuation, finalTotal: "1.00", finalUnitCost: "0.10" });
  expect(await screen.findByText("Custo total apurado")).toBeTruthy();
  expect(screen.queryByText(/Corrigir estimativa/)).toBeNull();
});

test("a OS de subproduto traz a estimativa preenchida com o custo calculado da ficha", async () => {
  const waiting = { ...valuation, estimateSource: null, estimatedUnitCost: null };
  const api = show(["orders.close"], {
    ...waiting,
    suggestion: { unitCost: "49.10", source: "Ficha do subproduto V1" },
  });
  expect(await screen.findByLabelText("Custo provisório por unidade (R$)")).toHaveProperty("value", "49,10");
  expect(screen.getByLabelText("Origem da estimativa")).toHaveProperty("value", "Ficha do subproduto V1");
  fireEvent.submit(screen.getByRole("button", { name: "Registrar estimativa" }).closest("form") as HTMLFormElement);
  await waitFor(() =>
    expect(api).toHaveBeenCalledWith("costs/internal-orders/os/estimate", "PUT", {
      unitCost: "49.10",
      source: "Ficha do subproduto V1",
    }),
  );
  cleanup();
  show(["orders.close"], { ...waiting, suggestion: null });
  expect(await screen.findByLabelText("Custo provisório por unidade (R$)")).toHaveProperty("value", "");
});

test("o consumo vinculado mostra a OS pelo número, nunca pelo identificador interno", async () => {
  const use = {
    orderId: "a8608dad-0000-4000-8000-000000000001",
    orderNumber: 1,
    reportId: "a8608dad-0000-4000-8000-000000000002",
    movementId: "m",
    quantity: "2",
    value: "50.00",
    adjustment: "10.00",
  };
  show(["orders.close"], { ...valuation, consumptions: [use] });
  fireEvent.click(await screen.findByText("Custos dos consumos vinculados"));
  const consumptions = screen.getByRole("table", { name: "Custos dos consumos vinculados" });
  expect(
    within(consumptions)
      .getAllByRole("cell")
      .map((cell) => cell.textContent),
  ).toEqual(["OS-0001", "2 PL", "R$\u00a050,00", "R$\u00a010,00"]);
  expect(document.body.textContent).not.toContain("a8608dad");
});

/** Revalidação R2CN01: "Registrar estimativa" mostra a confirmação depois que os valores tomam o lugar do formulário. */
test("a estimativa registrada confirma mesmo depois que o formulário sai da tela", async () => {
  let cost: object = { ...valuation, estimateSource: null, estimatedUnitCost: null };
  const api = vi.fn(async (_path: string, method?: string) => {
    if (method === "PUT") cost = valuation;
    return cost;
  });
  renderWithPlant(<IntermediateCost orderId="os" unitCode="PL" canEstimate revision={0} />, {
    api,
    actions: ["orders.close"],
  });
  fireEvent.change(await screen.findByLabelText("Custo provisório por unidade (R$)"), { target: { value: "0,03" } });
  fireEvent.change(screen.getByLabelText("Origem da estimativa"), { target: { value: "Ensaio" } });
  fireEvent.submit(screen.getByRole("button", { name: "Registrar estimativa" }).closest("form") as HTMLFormElement);
  await waitFor(() => expect(screen.queryByLabelText("Custo provisório por unidade (R$)")).toBeNull());
  expect(screen.getByText("Registro confirmado.")).toBeTruthy();
});
