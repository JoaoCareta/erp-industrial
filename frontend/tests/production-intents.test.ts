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
