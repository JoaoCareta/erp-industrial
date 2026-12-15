import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import React from "react";
import { render, screen, within, fireEvent } from "@testing-library/react";
import { expect, it } from "vitest";
import { CyclePlanner } from "../packages/engineering/src/components/CyclePlanner";
import { PublishedSheet } from "../packages/engineering/src/components/PublishedSheet";
import { cycleStages } from "../packages/engineering/src/domain/cyclePlan";
import type { Snapshot } from "../packages/engineering/src/domain/sheet";

it("arredonda cada peça para cortes inteiros antes de somar os minutos", () => {
  render(
    <CyclePlanner
      pieces={[{ name: "Casinha", quantity: 2, piecesPerPlate: 49, piecesPerCut: 49, minutesPerCut: 57 }]}
    />,
  );
  fireEvent.change(screen.getByLabelText("Quantidade de kits"), { target: { value: "150" } });
  expect(screen.getByText("228 min · 3 h 48 min")).toBeTruthy();
  expect(screen.getByText("300")).toBeTruthy();
  expect(screen.getByText("4")).toBeTruthy();
});
it("explica parâmetros incompletos e lote inválido", () => {
  const { container } = render(<CyclePlanner pieces={[{ name: "Antiga", quantity: 1 }]} />);
  const text = within(container);
  expect(text.getByText("Parâmetros pendentes")).toBeTruthy();
  fireEvent.change(text.getByLabelText("Quantidade de kits"), { target: { value: "0" } });
  expect(text.getByText("Informe um lote inteiro positivo.")).toBeTruthy();
});
it("contabiliza somente as etapas com tempo por ciclo", () => {
  const pieces = [
    { name: "Corte", quantity: 2, piecesPerCut: 98, minutesPerCut: 57, steps: [{ name: "Corte Laser" }] },
    { name: "Montagem final", quantity: 1, steps: [{ name: "Embalagem" }] },
  ];
  const view = render(<CyclePlanner pieces={pieces} />);
  expect(within(view.container).queryByText("Montagem final")).toBeNull();
  view.rerender(<CyclePlanner pieces={[pieces[1]]} />);
  expect(within(view.container).getByText("Esta ficha não tem tempo por ciclo.")).toBeTruthy();
});

it("recalcula cortes inteiros por peça nos limites de fichas atuais e antigas", () => {
  const pieces = [
    { name: "Base", quantity: 2, piecesPerPlate: 3, minutesPerCut: 4.5 },
    { name: "Tampa", quantity: 1, piecesPerCut: 4, minutesPerCut: 7 },
  ];
  const view = render(<CyclePlanner pieces={pieces} />);
  const planner = within(view.container);
  const lot = planner.getByLabelText("Quantidade de kits");
  function load(name: string) {
    const row = planner.getByRole("row", { name: new RegExp("^" + name + " ") });
    return within(row)
      .getAllByRole("cell")
      .slice(-4)
      .map((cell) => cell.textContent);
  }

  // Three kits fill the first cut exactly. The last cut of each piece runs for its full duration.
  fireEvent.change(lot, { target: { value: "3" } });
  expect(load("Base")).toEqual(["6", "1", "1,5", "4,5"]);
  expect(load("Tampa")).toEqual(["3", "1", "1,75", "7"]);
  const minutesPerCut = within(planner.getByRole("row", { name: /^Base / })).getAllByRole("cell")[3];
  expect(minutesPerCut.textContent).toBe("4,5");
  expect(planner.getByRole("status").textContent).toBe("11,5 min · 0 h 11,5 min");

  fireEvent.change(lot, { target: { value: "4" } });
  expect(load("Base")).toEqual(["8", "2", "1,5", "9"]);
  expect(load("Tampa")).toEqual(["4", "1", "1,75", "7"]);
  expect(planner.getByRole("status").textContent).toBe("16 min · 0 h 16 min");

  view.rerender(<CyclePlanner pieces={[pieces[0], { ...pieces[1], minutesPerCut: undefined }]} />);
  expect(load("Base")).toEqual(["8", "2", "1,5", "9"]);
  expect(load("Tampa")).toEqual(["4", "1", "—", "Parâmetros pendentes"]);
  expect(planner.getByRole("status").textContent).toBe("Total pendente. Confira os parâmetros de corte de cada peça.");
});

it("lê o corte da peça congelado na versão ao lado da linha antiga, que traz o próprio corte", () => {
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
  const { container } = render(<PublishedSheet view={view} />);
  const page = within(container);
  expect(page.getByText("Chalé A Branca · 1 por kit · Corte Laser → Limpeza · ficha da peça V2")).toBeTruthy();
  expect(page.getByText("Casinha Branca · 2 por kit · Corte Laser")).toBeTruthy();
  fireEvent.change(page.getByLabelText("Quantidade de kits"), { target: { value: "150" } });
  const load = (name: string) =>
    within(page.getByRole("row", { name: new RegExp("^" + name + " ") }))
      .getAllByRole("cell")
      .map((cell) => cell.textContent);
  expect(load("Chalé A Branca")).toEqual(["2,5", "33", "66", "60", "150", "3", "0,9091", "180"]);
  expect(load("Casinha Branca")).toEqual(["—", "49", "98", "57", "300", "4", "1,1633", "228"]);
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

it("a Vila Natalina 1 em 150 kits dá 34 ciclos e 2.458 min pelo bloco do laser e pelos campos do setor", () => {
  const block = village.map(({ plate, minutes, ...piece }) => ({
    ...piece,
    piecesPerPlate: plate,
    minutesPerCut: minutes,
    steps: [{ name: "Corte Laser" }],
  }));
  const fields = village.map(({ plate, minutes, ...piece }) => ({
    ...piece,
    steps: [
      {
        name: "Corte Laser",
        parameters: [{ kind: "time" as const, name: "Tempo de corte", minutes, every: plate * 2 }],
      },
    ],
  }));
  for (const pieces of [block, fields]) {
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
          steps: [step("Corte", time("Tempo de corte (min)", 57, 98)), step("Pintura", time("Secagem", 30, 200))],
        },
      ],
      productSteps: [step("Embalagem", time("Selagem", 5, 40)), step("Corte da caixa")],
    },
  } as unknown as Snapshot;
  const { container } = render(<PublishedSheet view={view} />);
  const page = within(container);
  expect(page.getByText("Planejamento por ciclo")).toBeTruthy();
  fireEvent.change(page.getByLabelText("Quantidade de kits"), { target: { value: "150" } });
  const load = (step: string) => {
    const table = within(page.getByRole("table", { name: step + " · carga por ciclo da ficha publicada" }));
    const [, row] = table.getAllByRole<HTMLTableRowElement>("row");
    return Array.from(row.cells, (cell) => cell.textContent);
  };
  expect(load("Corte")).toEqual(["Casinha · Tempo de corte", "—", "—", "98", "57", "300", "4", "1,1633", "228"]);
  expect(load("Pintura")).toEqual(["Casinha · Secagem", "—", "—", "200", "30", "300", "2", "0,3", "60"]);
  // A etapa do produto conta kits; a "Corte da caixa", sem tempo, não vira pendência do laser.
  expect(load("Embalagem")).toEqual(["Vila · Selagem", "—", "—", "40", "5", "150", "4", "0,125", "20"]);
  expect(page.getAllByRole("table")).toHaveLength(3);
  expect(page.getAllByRole("status").map((status) => status.textContent)).toEqual([
    "228 min · 3 h 48 min",
    "60 min · 1 h 0 min",
    "20 min · 0 h 20 min",
  ]);
});
