import React from "react";
import { cleanup, fireEvent, screen, waitFor } from "@testing-library/react";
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
