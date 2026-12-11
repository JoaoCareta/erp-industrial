import React from "react";
import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, expect, test } from "vitest";
import { MaterialTotals } from "../packages/production/src/components/common";

afterEach(cleanup);

const glue = { materialId: "cola", name: "Cola", unitCode: "g", initial: "50", consumed: "9.5", remaining: "40.5" };
const text = (term: string) => screen.queryByText(term)?.nextElementSibling?.textContent;

/** Composição, 7.4: a OS mostra a baixa automática e os ajustes do operador em separado. */
test("a OS mostra a baixa automática e o ajuste em separado", () => {
  render(<MaterialTotals material={{ ...glue, automatic: "10", adjusted: "-0.5" }} />);
  expect([text("Baixa automática"), text("Ajustes (sobra ou perda)"), text("Consumo apontado")]).toEqual([
    "10 g",
    "-0,5 g",
    "9,5 g",
  ]);
});

/** A OS antiga, sem baixa automática, segue só com o consumo apontado. */
test("a OS antiga mostra só o consumo apontado", () => {
  render(<MaterialTotals material={{ ...glue, automatic: "0", adjusted: "9.5" }} />);
  expect(screen.queryByText("Baixa automática")).toBeNull();
  expect(text("Consumo apontado")).toBe("9,5 g");
});

/** Varredura V16: na OS de intermediário o "por" é a unidade do intermediário, e não o kit. */
test("a OS de intermediário liberada mostra o por unidade do intermediário", () => {
  render(<MaterialTotals material={glue} perKit="0.5" unit="PL" />);
  expect(text("Por PL")).toBe("0,5 g");
  expect(screen.queryByText("Por kit")).toBeNull();
});

/** Varredura V03: liberada com falta, a reserva inicial é a que o estoque cobriu, e a falta que resta fica à vista. */
test("o material com falta mostra o reservado e a falta que resta", () => {
  const plate = { materialId: "cpl", name: "Chapa", unitCode: "C-PL", initial: "1", consumed: "0", remaining: "1" };
  render(<MaterialTotals material={{ ...plate, shortage: "1" }} />);
  expect([text("Reserva inicial"), text("Reserva restante"), text("Falta")]).toEqual(["1 C-PL", "1 C-PL", "1 C-PL"]);
  cleanup();
  render(<MaterialTotals material={glue} />);
  expect(screen.queryByText("Falta")).toBeNull();
});
