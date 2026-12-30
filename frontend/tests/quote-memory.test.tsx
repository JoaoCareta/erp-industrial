import React from "react";
import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, expect, test } from "vitest";
import type { Quote } from "../packages/costs/src/api";
import { QuoteLines, QuoteSummary } from "../packages/costs/src/components/QuoteMemory";

afterEach(cleanup);
/** A cotação de quem não vê os custos: as quantidades vêm, e todo valor vem nulo. */
const hidden: Quote = {
  method: "average",
  channel: "Direto",
  materials: [{ name: "MDF", quantity: "1", unit: "PL", unitCost: null, amount: null, calculated: false }],
  stages: [{ name: "Corte", minutes: "6", rate: null, amount: null }],
  materialTotal: null,
  labor: null,
  external: null,
  direct: null,
  price: null,
  missing: [],
};

test("a cotação sem os valores mostra — em todos, e não pede compra nem preço", () => {
  render(
    <>
      <QuoteSummary quote={hidden} note="" />
      <QuoteLines quote={hidden} />
    </>,
  );
  expect(screen.getByRole("row", { name: "MDF 1 PL — —" })).toBeTruthy();
  expect(screen.getByRole("row", { name: "Corte 6 min — —" })).toBeTruthy();
  expect(screen.queryAllByText(/Pendente|Sem custo|Valor parcial/)).toEqual([]);
  expect([...document.querySelectorAll(".price-row strong, .price-result")].map((value) => value.textContent)).toEqual([
    "—",
    "—",
    "—",
    "—",
  ]);
});
