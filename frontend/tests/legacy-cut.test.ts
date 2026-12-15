import { describe, expect, test } from "vitest";
import { currentPart, currentProduct, withKitQuantity } from "../packages/engineering/src/domain/legacyCut";
import type { PublishedPart } from "../packages/engineering/src/domain/part";
import type { PublishedPiece, RouteStep, Snapshot } from "../packages/engineering/src/domain/sheet";

// Os mesmos casos e valores do LegacyCutTest do servidor: a versão publicada chega com o corpo como foi gravado (ADR 0004).
const STEP = "Corte a Laser";
const plate = { materialId: "mdf", unitId: "pl", perPiece: null, step: null, plate: true };
const time = (minutes: number, every: number, name = "Tempo de corte") => ({ kind: "time", name, minutes, every });
const number = (name: string, value: number) => ({ kind: "number", name, value });

type Cut = { thicknessMm?: number | null; piecesPerPlate?: number | null; minutesPerCut?: number | null };
const part = (cut: Cut, input: object = plate, parameters: object[] = []) =>
  currentPart({
    inputs: [input],
    steps: [{ name: STEP, sectorId: "corte-a-laser", parameters, cutting: true }],
    stageMinutes: {},
    ...cut,
  } as unknown as PublishedPart);
const line = (quantity: number, steps: unknown[], cut: object) =>
  currentProduct({
    sheet: { pieces: [{ partId: "p", quantity, steps, ...cut }], materials: [] },
  } as unknown as Snapshot).sheet.pieces[0];
const parameters = (route: { steps: PublishedPiece["steps"] }) => (route.steps as RouteStep[]).map((s) => s.parameters);

describe("o corte a laser das fichas antigas", () => {
  test("a peça publicada vira os campos do cliente", () => {
    const strips = part({ thicknessMm: 6, piecesPerPlate: 237, minutesPerCut: 120 });
    // A marca gravada fica no corpo e ninguém mais a lê: a ficha em edição leva só nome, setor e parâmetros.
    expect(strips).toStrictEqual({
      inputs: [{ materialId: "mdf", unitId: "pl", perPiece: null, step: STEP, piecesPerUnit: 237, unitsPerCycle: 2 }],
      steps: [
        {
          name: STEP,
          sectorId: "corte-a-laser",
          cutting: true,
          parameters: [time(120, 474), number("Espessura (mm)", 6)],
        },
      ],
      stageMinutes: {},
    });
    const plain = { materialId: "mdf", unitId: "pl", perPiece: 1, step: null, plate: false };
    const front = part({ thicknessMm: 2.5, piecesPerPlate: 3, minutesPerCut: 11 }, plain);
    expect(front.inputs).toStrictEqual([{ materialId: "mdf", unitId: "pl", perPiece: 1, step: null }]);
    expect(parameters(front)).toStrictEqual([[time(11, 6), number("Espessura (mm)", 2.5)]]);
    expect(part({ piecesPerPlate: 33 }, { ...plate, step: "Outra" }).inputs[0].step).toBe("Outra");
  });

  test("só os minutos ou só as peças por placa ficam guardados como Número", () => {
    const plain = { ...plate, plate: false };
    expect(parameters(part({ minutesPerCut: 57 }, plain))).toStrictEqual([[number("Minutos por corte", 57)]]);
    expect(parameters(part({ piecesPerPlate: 33 }, plain))).toStrictEqual([[number("Peças por placa", 33)]]);
    expect(parameters(part({ thicknessMm: null, piecesPerPlate: null, minutesPerCut: null }, plain))).toStrictEqual([
      [],
    ]);
    expect(parameters(line(1, ["Corte"], { piecesPerCut: 66 }))).toStrictEqual([[number("Peças por corte", 66)]]);
  });

  test("o parâmetro do cliente com o mesmo nome fica e o traduzido ganha (laser)", () => {
    const own = [number("tempo de Corte", 4), number("Espessura (mm)", 5)];
    expect(parameters(part({ thicknessMm: 6, piecesPerPlate: 237, minutesPerCut: 120 }, plate, own))).toStrictEqual([
      [...own, time(120, 474, "Tempo de corte (laser)"), number("Espessura (mm) (laser)", 6)],
    ]);
  });

  test("a linha antiga conta o ciclo em kits", () => {
    const cut = { thicknessMm: 2.5, piecesPerPlate: 49, minutesPerCut: 57 };
    expect(line(2, ["Corte Laser", "Limpeza"], cut)).toStrictEqual({
      partId: "p",
      quantity: 2,
      steps: [{ name: "Corte Laser", parameters: [time(57, 49), number("Espessura (mm)", 2.5)] }, "Limpeza"],
    });
    expect(parameters(line(3, ["Corte"], { ...cut, thicknessMm: undefined }))).toStrictEqual([[time(171, 98)]]);
    expect(line(2, ["Pintura", "Corte"], { piecesPerCut: 10, minutesPerCut: 3 }).steps).toStrictEqual([
      "Pintura",
      { name: "Corte", parameters: [time(3, 5)] },
    ]);
  });

  test("com outra quantidade por kit o ciclo tem as mesmas peças; o tempo por kit e a quantidade vazia ficam como estão", () => {
    const own = { kind: "time" as const, name: "Montagem", minutes: 2 };
    const steps = [{ name: STEP, parameters: [time(1.1, 4) as typeof own, own] }, { name: "Dobra" }];
    const cycles = (from: number, to: number) => withKitQuantity(steps, from, to)[0].parameters;
    expect(cycles(2, 4)).toEqual([time(1.1, 2), own]);
    expect(cycles(2, 3)).toEqual([time(3.3, 8), own]);
    expect(cycles(2, 0)).toEqual([time(1.1, 4), own]);
    expect(cycles(0, 2)).toEqual([time(1.1, 4), own]);
    expect(withKitQuantity(steps, 2, 4)[1]).toEqual({ name: "Dobra" });
  });

  test("o minuto antigo da etapa de corte sai com o bloco completo e fica sem ele", () => {
    const stageMinutes = { Corte: 9, Pintura: 2 };
    const steps = ["Corte", "Pintura"];
    const whole = line(1, steps, { piecesPerPlate: 33, minutesPerCut: 57, stageMinutes });
    expect(whole.stageMinutes).toStrictEqual({ Pintura: 2 });
    expect(line(1, steps, { piecesPerPlate: 33, stageMinutes }).stageMinutes).toStrictEqual(stageMinutes);
  });

  test("a etapa é a marcada; sem marca, a que cita corte ou laser, ou a primeira", () => {
    const step = (...steps: unknown[]) =>
      (line(1, steps, { piecesPerPlate: 10, minutesPerCut: 4 }).steps as RouteStep[]).find((s) => s.parameters)?.name;
    expect(step("Recorte", { name: "Chapa", cutting: true }, { name: "Fresa", cutting: true })).toBe("Chapa");
    expect(step({ name: "Dobra", cutting: false }, { name: "Chapa", cutting: true })).toBe("Chapa");
    expect(step("Lixa", "Laser CNC", "Corte")).toBe("Laser CNC");
    expect(step("Lixa", "Recorte")).toBe("Recorte");
    expect(step("Pintura", "Lixa")).toBe("Pintura");
  });

  test("a ficha sem nada do laser e a linha sem roteiro ficam como estão", () => {
    const steps = [{ name: STEP, sectorId: null, parameters: [time(120, 474)] }];
    const sheet = { inputs: [{ materialId: "mdf", unitId: "pl", piecesPerUnit: 237 }], steps } as PublishedPart;
    expect(currentPart(sheet)).toStrictEqual(sheet);
    const cut = { thicknessMm: null, piecesPerPlate: null, piecesPerCut: null, minutesPerCut: null };
    expect(line(2, [], { ...cut, stageMinutes: {} })).toStrictEqual({
      partId: "p",
      quantity: 2,
      steps: [],
      stageMinutes: {},
    });
    const unrouted = line(2, [], { piecesPerPlate: 49, minutesPerCut: 57 });
    expect(unrouted).toStrictEqual({ partId: "p", quantity: 2, steps: [] });
  });

  test("a ficha da peça congelada no produto também é traduzida", () => {
    const sheet = { inputs: [plate], steps: ["Corte"], piecesPerPlate: 33, minutesPerCut: 6.6 };
    const view = {
      version: 1,
      sheet: { pieces: [{ partId: "p", quantity: 1, steps: [] }], materials: [], productSteps: ["Caixa"] },
      partSheets: [{ version: 3, snapshot: { part: { id: "p" }, sheet } }],
    };
    const product = currentProduct(view as unknown as Snapshot);
    expect(product.partSheets).toStrictEqual([
      { version: 3, snapshot: { part: { id: "p" }, sheet: currentPart(sheet as unknown as PublishedPart) } },
    ]);
    expect(product.sheet.productSteps).toStrictEqual(["Caixa"]);
    expect(currentProduct({ ...view, partSheets: undefined } as unknown as Snapshot).partSheets).toBeUndefined();
  });
});
