import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import React from "react";
import { render, screen, within, fireEvent } from "@testing-library/react";
import { expect, it } from "vitest";
import { CyclePlanner } from "../packages/engineering/src/components/CyclePlanner";
import { PublishedSheet } from "../packages/engineering/src/components/PublishedSheet";
import { cycleStages } from "../packages/engineering/src/domain/cyclePlan";
import { currentProduct } from "../packages/engineering/src/domain/legacyCut";
import { pieceSteps, type Snapshot } from "../packages/engineering/src/domain/sheet";

/** A peça com um tempo "a cada" no Corte Laser, como a ficha o guarda. */
const cutPiece = (name: string, quantity: number, minutes: number, every: number) => ({
  name,
  quantity,
  steps: [{ name: "Corte Laser", parameters: [{ kind: "time" as const, name: "Tempo de corte", minutes, every }] }],
});

it("arredonda cada peça para ciclos inteiros antes de somar os minutos", () => {
  render(<CyclePlanner pieces={[cutPiece("Casinha", 2, 57, 98)]} />);
  fireEvent.change(screen.getByLabelText("Quantidade de unidades"), { target: { value: "150" } });
  expect(screen.getByText("228 min · 3 h 48 min")).toBeTruthy();
  expect(screen.getByText("300")).toBeTruthy();
  expect(screen.getByText("4")).toBeTruthy();
});
it("explica o lote inválido", () => {
  const { container } = render(<CyclePlanner pieces={[cutPiece("Casinha", 2, 57, 98)]} />);
  const text = within(container);
  fireEvent.change(text.getByLabelText("Quantidade de unidades"), { target: { value: "0" } });
  expect(text.getByText("Informe um lote inteiro positivo.")).toBeTruthy();
  expect(text.queryByRole("table")).toBeNull();
});
it("contabiliza somente as etapas com tempo por ciclo", () => {
  const pieces = [
    cutPiece("Corte", 2, 57, 98),
    { name: "Montagem final", quantity: 1, steps: [{ name: "Embalagem" }, { name: "Corte da caixa" }] },
  ];
  const view = render(<CyclePlanner pieces={pieces} />);
  expect(within(view.container).queryByText(/Montagem final/)).toBeNull();
  view.rerender(<CyclePlanner pieces={[pieces[1]]} />);
  expect(within(view.container).getByText("Esta ficha não tem tempo por ciclo.")).toBeTruthy();
});

it("a peça que passa pela etapa sem tempo por ciclo aparece fora do total", () => {
  const step = (minutes?: number) => ({
    name: "corte laser",
    parameters: minutes ? [{ kind: "time" as const, name: "Tempo", minutes }] : [],
  });
  const pieces = [
    cutPiece("Casinha", 2, 57, 98),
    cutPiece("Moinho", 1, 93, 32),
    { name: "Chalé", quantity: 1, steps: [step(), { name: "Limpeza" }] },
    { name: "Telhado", quantity: 1, steps: [step(2)] },
    { name: "Caixa", quantity: 1, steps: [{ name: "Limpeza" }] },
  ];
  const view = render(<CyclePlanner pieces={pieces} />);
  const planner = within(view.container);
  expect(planner.getByText("Sem tempo por ciclo, fora do total: Chalé, Telhado.")).toBeTruthy();
  view.rerender(<CyclePlanner pieces={[pieces[0], pieces[4]]} />);
  expect(planner.queryByText(/fora do total/)).toBeNull();
});

it("recalcula ciclos inteiros por peça nos limites do ciclo", () => {
  const view = render(<CyclePlanner pieces={[cutPiece("Base", 2, 4.5, 6), cutPiece("Tampa", 1, 7, 4)]} />);
  const planner = within(view.container);
  fireEvent.click(planner.getByText("Planejamento por ciclo"));
  const lot = planner.getByLabelText("Quantidade de unidades");
  const load = (name: string) =>
    within(planner.getByRole("row", { name: new RegExp("^" + name + " Tempo de corte ") }))
      .getAllByRole("cell")
      .slice(1)
      .map((cell) => cell.textContent);

  // Three kits fill the first cut exactly. The last cut of each piece runs for its full duration.
  fireEvent.change(lot, { target: { value: "3" } });
  expect(load("Base")).toEqual(["6", "4,5", "6", "1", "1,5", "4,5"]);
  expect(load("Tampa")).toEqual(["4", "7", "3", "1", "1,75", "7"]);
  expect(planner.getByRole("status").textContent).toBe("11,5 min · 0 h 11,5 min");

  fireEvent.change(lot, { target: { value: "4" } });
  expect(load("Base")).toEqual(["6", "4,5", "8", "2", "1,5", "9"]);
  expect(load("Tampa")).toEqual(["4", "7", "4", "1", "1,75", "7"]);
  expect(planner.getByRole("status").textContent).toBe("16 min · 0 h 16 min");
});

it("a versão antiga mostra o corte da linha e o da ficha congelada pelos campos do cliente, com a mesma carga", () => {
  const item = (id: string, name: string) => ({ id, kind: "part", value: { code: id, name, active: true } });
  const chalet = item("chale", "Chalé A Branca");
  const frozen = {
    version: 2,
    snapshot: {
      part: chalet,
      sheet: { inputs: [], steps: ["Corte Laser", "Limpeza"], thicknessMm: 2.5, piecesPerPlate: 33, minutesPerCut: 60 },
    },
  };
  const old = { partId: "casa", quantity: 2, steps: ["Corte Laser"], piecesPerPlate: 49, minutesPerCut: 57 };
  const view = {
    version: 1,
    product: item("vila", "Vila"),
    sheet: { pieces: [{ partId: "chale", quantity: 1, steps: [] }, old], materials: [] },
    parts: [chalet, item("casa", "Casinha Branca")],
    materials: [],
    partSheets: [frozen],
  } as unknown as Snapshot;
  const { container } = render(<PublishedSheet view={currentProduct(view)} />);
  const page = within(container);
  expect(page.getByRole("row", { name: "Chalé A Branca 1 Corte Laser → Limpeza V2" })).toBeTruthy();
  expect(page.getByRole("row", { name: "Casinha Branca 2 Corte Laser —" })).toBeTruthy();
  fireEvent.click(page.getByText("Planejamento por ciclo"));
  fireEvent.change(page.getByLabelText("Quantidade de unidades"), { target: { value: "150" } });
  const load = (name: string) =>
    within(page.getByRole("row", { name: new RegExp("^" + name + " Tempo de corte ") }))
      .getAllByRole("cell")
      .slice(1)
      .map((cell) => cell.textContent);
  expect(load("Chalé A Branca")).toEqual(["66", "60", "150", "3", "0,9091", "180"]);
  expect(load("Casinha Branca")).toEqual(["98", "57", "300", "4", "1,1633", "228"]);
  expect(page.getByRole("status").textContent).toBe("408 min · 6 h 48 min");
});

/** Vila Natalina 1 de produção: as onze peças do corte, do Planejamento Laser PCP da planilha, em 150 kits. */
const cells: Record<string, number> = JSON.parse(
  readFileSync(resolve(__dirname, "../../erp/app/src/test/resources/workbook-oracle.json"), "utf8"),
).scenarios.original.cells;
const village = Array.from({ length: 11 }, (_, index) => {
  const cell = (column: string) => cells["14!" + column + (index + 7)];
  return { name: "Peça " + (index + 1), quantity: cell("D"), plate: cell("F"), minutes: cell("H") };
});

it("a Vila Natalina 1 em 150 kits dá 34 ciclos e 2.458 min na versão antiga e pelos campos do setor", () => {
  const fields = village.map(({ name, quantity, plate, minutes }) => cutPiece(name, quantity, minutes, plate * 2));
  const lines = village.map(({ name, quantity, plate, minutes }) => ({
    partId: name,
    quantity,
    steps: ["Corte Laser", "Limpeza"],
    piecesPerPlate: plate,
    minutesPerCut: minutes,
  }));
  const view = currentProduct({ sheet: { pieces: lines, materials: [] } } as unknown as Snapshot);
  const old = view.sheet.pieces.map((line) => ({ ...line, name: line.partId, steps: pieceSteps(view, line) }));
  for (const pieces of [old, fields]) {
    const stages = cycleStages(pieces, 150);
    expect(stages.map(({ step, minutes }) => [step, minutes])).toEqual([["Corte Laser", 2458]]);
    expect(stages[0].rows.reduce((sum, row) => sum + Number(row.cycles), 0)).toBe(34);
  }
});

it("a ficha só com campos do setor mostra uma tabela e um total por etapa, do produto inclusive", () => {
  const time = (name: string, minutes: number, every: number) => ({ kind: "time", name, minutes, every });
  const step = (name: string, ...parameters: object[]) => ({ name, parameters });
  const item = (id: string, name: string) => ({ id, value: { code: id, name, active: true } });
  const view = {
    version: 1,
    product: item("vila", "Vila"),
    parts: [item("casa", "Casinha")],
    materials: [],
    sheet: {
      materials: [],
      pieces: [
        {
          partId: "casa",
          quantity: 2,
          steps: [step("Corte", time("Tempo de corte (min)", 57, 49)), step("Pintura", time("Secagem", 30, 100))],
        },
      ],
      productSteps: [step("Embalagem", time("Selagem", 5, 40)), step("Corte da caixa")],
    },
  } as unknown as Snapshot;
  const { container } = render(<PublishedSheet view={view} />);
  const page = within(container);
  expect(page.getByText("Planejamento por ciclo")).toBeTruthy();
  fireEvent.change(page.getByLabelText("Quantidade de unidades"), { target: { value: "150" } });
  const load = (step: string) => {
    const table = within(page.getByRole("table", { name: step + " · carga por ciclo da ficha publicada" }));
    const [, row] = table.getAllByRole<HTMLTableRowElement>("row");
    return Array.from(row.cells, (cell) => cell.textContent);
  };
  // A linha da peça conta kits: 57 min a cada 49 kits de 2 peças são 98 peças por ciclo.
  expect(load("Corte")).toEqual(["Casinha Tempo de corte", "98", "57", "300", "4", "1,1633", "228"]);
  expect(load("Pintura")).toEqual(["Casinha Secagem", "200", "30", "300", "2", "0,3", "60"]);
  // A etapa do produto conta kits; a "Corte da caixa", sem tempo, fica de fora.
  expect(load("Embalagem")).toEqual(["Vila Selagem", "40", "5", "150", "4", "0,125", "20"]);
  expect(page.getAllByRole("table", { name: /carga por ciclo/ })).toHaveLength(3);
  expect(page.getAllByRole("status").map((status) => status.textContent)).toEqual([
    "228 min · 3 h 48 min",
    "60 min · 1 h 0 min",
    "20 min · 0 h 20 min",
  ]);
});
