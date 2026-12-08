import React from "react";
import { render, screen, within, fireEvent } from "@testing-library/react";
import { expect, it } from "vitest";
import { LaserPlanner } from "../packages/engineering/src/components/LaserPlanner";

it("arredonda cada peça para cortes inteiros antes de somar os minutos", () => {
  render(
    <LaserPlanner
      pieces={[{ name: "Casinha", quantity: 2, piecesPerPlate: 49, piecesPerCut: 49, minutesPerCut: 57 }]}
    />,
  );
  fireEvent.change(screen.getByLabelText("Quantidade de kits"), { target: { value: "150" } });
  expect(screen.getByText("228 min · 3 h 48 min")).toBeTruthy();
  expect(screen.getByText("300")).toBeTruthy();
  expect(screen.getByText("4")).toBeTruthy();
});
it("explica parâmetros incompletos e lote inválido", () => {
  const { container } = render(<LaserPlanner pieces={[{ name: "Antiga", quantity: 1 }]} />);
  const text = within(container);
  expect(text.getByText("Parâmetros pendentes")).toBeTruthy();
  fireEvent.change(text.getByLabelText("Quantidade de kits"), { target: { value: "0" } });
  expect(text.getByText("Informe um lote inteiro positivo.")).toBeTruthy();
});
it("contabiliza somente as operações de corte do roteiro", () => {
  const pieces = [
    { name: "Corte", quantity: 2, piecesPerCut: 98, minutesPerCut: 57, steps: [{ name: "Corte Laser" }] },
    { name: "Montagem final", quantity: 1, steps: [{ name: "Embalagem" }] },
  ];
  const view = render(<LaserPlanner pieces={pieces} />);
  expect(within(view.container).queryByText("Montagem final")).toBeNull();
  view.rerender(<LaserPlanner pieces={[pieces[1]]} />);
  expect(within(view.container).getByText("Esta ficha não contém operações de corte.")).toBeTruthy();
});

it("recalcula cortes inteiros por peça nos limites de fichas atuais e antigas", () => {
  const pieces = [
    { name: "Base", quantity: 2, piecesPerPlate: 3, minutesPerCut: 4.5 },
    { name: "Tampa", quantity: 1, piecesPerCut: 4, minutesPerCut: 7 },
  ];
  const view = render(<LaserPlanner pieces={pieces} />);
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
  expect(planner.getByRole("status").textContent).toBe("11,5 min · 0 h 11,5 min");

  fireEvent.change(lot, { target: { value: "4" } });
  expect(load("Base")).toEqual(["8", "2", "1,5", "9"]);
  expect(load("Tampa")).toEqual(["4", "1", "1,75", "7"]);
  expect(planner.getByRole("status").textContent).toBe("16 min · 0 h 16 min");

  view.rerender(<LaserPlanner pieces={[pieces[0], { ...pieces[1], minutesPerCut: undefined }]} />);
  expect(load("Base")).toEqual(["8", "2", "1,5", "9"]);
  expect(load("Tampa")).toEqual(["4", "1", "—", "Parâmetros pendentes"]);
  expect(planner.getByRole("status").textContent).toBe("Total pendente. Confira os parâmetros de corte de cada peça.");
});
