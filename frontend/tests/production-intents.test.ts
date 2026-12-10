import { expect, test } from "vitest";
import { parseReport } from "../packages/production/src/domain/intents";

const intent = (data: Record<string, unknown>) => ({
  orderId: "o1",
  requestId: "r1",
  data: { pieceIndex: 0, stepIndex: 1, ...data },
});

test("apontamento offline aceita só perda e recusa contagens vazias ou negativas", () => {
  expect(parseReport(intent({ quantity: 0, lost: 3, consumption: null }))?.data).toEqual({
    pieceIndex: 0,
    stepIndex: 1,
    quantity: 0,
    consumption: null,
    lost: 3,
  });
  expect(parseReport(intent({ quantity: 2, consumption: null }))?.data).not.toHaveProperty("lost");
  for (const bad of [
    { quantity: 0, lost: 0 },
    { quantity: -1, lost: 2 },
    { quantity: 2, lost: -1 },
    { quantity: 1, pieceIndex: -1 },
  ]) {
    expect(parseReport(intent({ consumption: null, ...bad }))).toBeNull();
  }
  expect(parseReport({ orderId: "o1" })).toBeNull();
});

/** Composição, 7.3: o ajuste offline guarda o sinal da sobra e recusa o que não é decimal. */
test("apontamento offline aceita ajuste de sobra negativo", () => {
  const consumption = { materialId: "m1", quantity: "-1.5" };
  expect(parseReport(intent({ quantity: 1, consumption }))?.data.consumption).toEqual(consumption);
  for (const quantity of ["--1", "-", "1-", -1]) {
    expect(parseReport(intent({ quantity: 1, consumption: { materialId: "m1", quantity } }))).toBeNull();
  }
});

/** Economia: a intenção guardada antes da lista mantém o ajuste antigo, que o servidor ainda entende. */
test("intenção guardada com consumption objeto continua o ajuste antigo", () => {
  const legacy = { materialId: "m1", quantity: "1.5" };
  expect(parseReport(intent({ quantity: 1, consumption: legacy }))?.data.consumption).toEqual(legacy);
  const list = [
    { materialId: "m1", quantity: "0" },
    { materialId: "m2", quantity: "2.5", extra: true },
  ];
  expect(parseReport(intent({ quantity: 1, consumption: list }))?.data.consumption).toEqual([
    { materialId: "m1", quantity: "0" },
    { materialId: "m2", quantity: "2.5" },
  ]);
  expect(parseReport(intent({ quantity: 1, consumption: [] }))?.data.consumption).toEqual([]);
});

test("lista com material repetido é descartada", () => {
  const twice = [
    { materialId: "m1", quantity: "1" },
    { materialId: "m1", quantity: "2" },
  ];
  expect(parseReport(intent({ quantity: 1, consumption: twice }))).toBeNull();
  for (const bad of [[{ materialId: "m1", quantity: "-1" }], [{ materialId: "", quantity: "1" }], ["m1"]])
    expect(parseReport(intent({ quantity: 1, consumption: bad }))).toBeNull();
});

/** Estoque de peças: o apontamento que leva só excedente (o lote já esgotado) também espera a rede na fila. */
test("apontamento só de excedente entra na fila offline", () => {
  const onlyExcess = { quantity: 0, excess: 3, excessLost: 1, excessTo: "next", consumption: [] };
  expect(parseReport(intent(onlyExcess))?.data).toEqual({ pieceIndex: 0, stepIndex: 1, ...onlyExcess });
  expect(parseReport(intent({ quantity: 0, excessLost: 2, consumption: [] }))?.data).toEqual({
    pieceIndex: 0,
    stepIndex: 1,
    quantity: 0,
    excessLost: 2,
    consumption: [],
  });
  expect(parseReport(intent({ quantity: 2, excess: 0, excessTo: "stock", consumption: [] }))?.data).toEqual({
    pieceIndex: 0,
    stepIndex: 1,
    quantity: 2,
    excessTo: "stock",
    consumption: [],
  });
  for (const bad of [
    { quantity: 0, excess: 0, excessLost: 0 },
    { quantity: 1, excess: -1 },
    { quantity: 1, excessLost: 1.5 },
    { quantity: 1, excess: 1, excessTo: "fora" },
  ])
    expect(parseReport(intent({ consumption: [], ...bad }))).toBeNull();
});
