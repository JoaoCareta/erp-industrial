import React from "react";
import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, expect, test } from "vitest";
import { UsedMaterials, type UsedMaterial } from "../packages/production/src/components/MaterialTable";
import { closedMaterial } from "../packages/production/src/domain/order";
import { materialAccount, materialRow } from "./support/production";

afterEach(cleanup);

const glue = { materialId: "cola", name: "Cola", unitCode: "g", initial: "50", consumed: "9.5", remaining: "40.5" };
const show = (...lines: UsedMaterial[]) => render(<UsedMaterials lines={lines} />);

/** Composição, 7.4: a OS mostra a baixa automática e os ajustes do operador em separado, agora em "Ver conta" (item 94). */
test("a conta do material mostra a baixa automática e o ajuste em separado", async () => {
  show({ material: { ...glue, automatic: "10", adjusted: "-0.5" } });
  expect(await materialRow("Cola")).toEqual({ "Consumo apontado": "9,5 g", "Reserva restante": "40,5 g" });
  expect((await materialAccount("Cola")).values).toEqual({
    "Reserva inicial": "50,0 g",
    "Baixa automática": "10,0 g",
    "Ajustes (sobra ou perda)": "-0,5 g",
  });
});

/** A OS antiga, sem baixa automática, segue só com o consumo apontado. */
test("a OS antiga mostra só o consumo apontado", async () => {
  show({ material: { ...glue, automatic: "0", adjusted: "9.5" } });
  expect((await materialRow("Cola"))["Consumo apontado"]).toBe("9,5 g");
  expect((await materialAccount("Cola")).values).toEqual({ "Reserva inicial": "50,0 g" });
});

/** Validação de 30/12: o que saiu na chegada das peças entra na conta da OS encerrada, e o devolvido fecha com o saldo. */
test("a OS encerrada desconta do devolvido o que saiu na chegada das peças", async () => {
  const box = {
    ...glue,
    materialId: "caixa",
    name: "Caixa",
    unitCode: "CX",
    initial: "4",
    consumed: "0",
    remaining: "0",
  };
  const used = { ...box, arrival: "3" };
  show({ material: used, closed: closedMaterial(used, null) });
  expect(await materialRow("Caixa")).toEqual({
    "Reserva inicial": "4 CX",
    "Consumo apontado": "0 CX",
    "Perda no encerramento": "0 CX",
    "Devolvido ao estoque": "1 CX",
  });
  expect((await materialAccount("Caixa")).values).toEqual({ "Saída na chegada das peças": "3 CX" });
});

/** Varredura V16: na OS de intermediário o "por" é a unidade do intermediário, e não o kit. */
test("a OS de intermediário liberada mostra o por unidade do intermediário", async () => {
  show({ material: glue, perKit: "0.5", unit: "PL" });
  expect((await materialAccount("Cola")).values).toEqual({ "Por PL": "0,5 g", "Reserva inicial": "50,0 g" });
});

/** Varredura V03: liberada com falta, a falta que resta fica na linha, em destaque; sem falta, a coluna nem aparece. */
test("o material com falta mostra o reservado e a falta que resta", async () => {
  const plate = { materialId: "cpl", name: "Chapa", unitCode: "C-PL", initial: "1", consumed: "0", remaining: "1" };
  show({ material: { ...plate, shortage: "1" } }, { material: glue });
  expect(await materialRow("Chapa")).toEqual({
    "Consumo apontado": "0 C-PL",
    "Reserva restante": "1 C-PL",
    Falta: "1 C-PL",
  });
  expect(screen.getByText("1 C-PL", { selector: ".is-short" })).toBeTruthy();
  expect((await materialRow("Cola")).Falta).toBe("0,0 g");
  cleanup();
  show({ material: glue });
  expect(screen.queryByText("Falta")).toBeNull();
});

/** Item 94: número e unidade ficam juntos; só a unidade com mais de 8 caracteres pode quebrar de linha. */
test("só a unidade comprida pode quebrar de linha", () => {
  show(
    { material: { ...glue, unitCode: "VAL-UNID" } },
    { material: { ...glue, materialId: "fio", unitCode: "ROLO-50-M" } },
  );
  const rows = screen.getAllByRole("row").slice(1);
  expect(rows.map((row) => row.hasAttribute("data-long-unit"))).toEqual([false, true]);
});

/** Item 98: as casas são as mesmas na linha inteira, e o consumo pequeno nunca some. */
test("os números do material alinham pelas casas do que mais tem, sem esconder 0,0037", async () => {
  show({ material: { ...glue, initial: "2.000000", consumed: "0.003700", remaining: "1.996300" } });
  expect(await materialRow("Cola")).toEqual({ "Consumo apontado": "0,0037 g", "Reserva restante": "1,9963 g" });
  expect((await materialAccount("Cola")).values).toEqual({ "Reserva inicial": "2,0000 g" });
});

/** Encerrada, a linha é o fim do material: a perda do encerramento e o que voltou ao estoque. */
test("na OS encerrada a linha diz a perda e o devolvido", async () => {
  show({ material: glue, closed: { loss: "0.5", returned: "40" } });
  expect(await materialRow("Cola")).toEqual({
    "Reserva inicial": "50,0 g",
    "Consumo apontado": "9,5 g",
    "Perda no encerramento": "0,5 g",
    "Devolvido ao estoque": "40,0 g",
  });
  expect(screen.queryByRole("button")).toBeNull();
});
