import React from "react";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { fireEvent, render, screen, within } from "@testing-library/react";
import { expect, it } from "vitest";
import { CyclePlanner } from "../packages/engineering/src/components/CyclePlanner";
import { OrderDetail } from "../packages/production/src";
import { renderWithPlant } from "./support/renderWithPlant";

const source = JSON.parse(
  readFileSync(resolve(__dirname, "../../erp/app/src/test/resources/workbook-oracle.json"), "utf8"),
);
const cells: Record<string, number> = source.scenarios.original.cells;
function numberAt(sheet: number, cell: string): number {
  const address = sheet + "!" + cell;
  expect(cells[address], address).toBeTypeOf("number");
  return cells[address];
}
const cutRows = Array.from({ length: 11 }, (_, index) => index + 7);
// The order of these public process names comes from Estrutura Roteiros I55:K55 and I66:K66.
const route = ["Corte Laser", "Limpeza", "Emb. Parcial"];
const finishing = ["Checklist", "Embalagem Final", "Etiquetagem"];
/** O corte da linha: H minutos a cada G peças (as duas placas do ciclo). */
const cutTime = (row: number) => ({
  kind: "time" as const,
  name: "Tempo de corte",
  minutes: numberAt(14, "H" + row),
  every: numberAt(14, "G" + row),
});
const parts = () =>
  cutRows.map((row) => ({
    name: "Peça " + row,
    quantity: numberAt(14, "D" + row),
    steps: route.map((name) => ({ name, ...(name === route[0] && { parameters: [cutTime(row)] }) })),
  }));
const portuguese = new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 4 });

it("confere necessidade, rendimento, cortes, minutos por kit e carga das onze linhas de laser com o Excel", () => {
  render(<CyclePlanner pieces={[...parts(), { name: "Finalização", quantity: 1, steps: [{ name: "Embalagem" }] }]} />);
  fireEvent.click(screen.getByText("Planejamento por ciclo"));
  fireEvent.change(screen.getByLabelText("Quantidade de unidades"), { target: { value: String(numberAt(14, "C4")) } });
  const rows = within(screen.getByRole("table")).getAllByRole("row").slice(1);
  expect(rows).toHaveLength(cutRows.length);
  for (const [i, row] of cutRows.entries()) {
    // A primeira coluna é a peça.
    const quantities = within(rows[i])
      .getAllByRole("cell")
      .slice(1)
      .map((cell) => cell.textContent);
    // G,H,E,C,I are the Excel detail columns in the order presented by the ERP.
    expect(quantities, "Planejamento Laser PCP, linha " + row).toEqual([
      ...["G", "H", "E", "C"].map((column) => String(numberAt(14, column + row))),
      portuguese.format(numberAt(2, "M" + (55 + i))),
      String(numberAt(14, "I" + row)),
    ]);
  }
  const minutes = cutRows.reduce((sum, row) => sum + numberAt(14, "I" + row), 0);
  expect(screen.getByRole("status").textContent).toBe(
    portuguese.format(minutes) + " min · " + Math.trunc(minutes / 60) + " h " + (minutes % 60) + " min",
  );
});

it("confere lote, quantidades e roteiro impresso contra as doze linhas da ordem selecionada no Excel", async () => {
  const pieces = [...parts(), { name: "Finalização", quantity: 1, steps: finishing.map((name) => ({ name })) }];
  const order = {
    id: "order",
    number: 1,
    productId: "product",
    productCode: "P",
    productName: "Produto de ensaio",
    quantity: numberAt(4, "D5"),
    version: 1,
    status: "draft",
    createdAt: "2026-11-28T12:00:00Z",
    releasedAt: null,
    materials: [],
    pieces: pieces.map((p) => ({ name: p.name, perKit: p.quantity, steps: p.steps })),
  };
  const api = async (path: string) => {
    expect(path).toBe("production-orders/order");
    return order;
  };
  const { container } = renderWithPlant(<OrderDetail orderId="order" />, { api, accountId: "operator" });
  await screen.findByRole("heading", { name: order.productName });
  expect(container.querySelector(".order-lot strong")?.textContent).toBe(numberAt(6, "C6") + " unidades");
  const rows = Array.from(container.querySelectorAll<HTMLTableRowElement>(".print-routing tbody tr"));
  expect(rows).toHaveLength(12);
  expect(container.querySelector(".print-routing thead tr:last-child th:last-child")?.textContent).toBe("Assinatura");
  for (const [index, row] of rows.entries()) {
    expect(row.cells[4]?.textContent).toBe("");
    expect(row.cells[2].textContent, "Imprimir OS, linha " + (11 + index)).toBe(
      String(numberAt(6, "D" + (11 + index))),
    );
    // E11:E21 and E22 use " > " between the stages; the printed ERP route uses an arrow.
    expect(row.cells[3].textContent).toBe(
      index < 11 ? "Corte Laser → Limpeza → Emb. Parcial" : "Checklist → Embalagem Final → Etiquetagem",
    );
  }
});
