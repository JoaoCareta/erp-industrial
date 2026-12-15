import { describe, expect, test } from "vitest";
import type { Catalog } from "../packages/engineering/src/domain/catalog";
import { toJson } from "../packages/shared/src/api/http";
import {
  consumedAt,
  editPart,
  firstPart,
  inputsAt,
  toPartSheet,
  withPartRoute,
  type EditablePart,
} from "../packages/engineering/src/domain/part";

const step = (name: string, minutes?: number) => ({
  name,
  sectorId: null,
  parameters: minutes ? [{ kind: "time" as const, name: "Tempo da etapa", minutes }] : [],
});

/** O Chalé do plano: 1/33 da placa branca pintada no corte e 0,01 kg de cola na montagem. */
const published = {
  inputs: [
    { materialId: "pintada", unitId: "pl", perPiece: null, step: null, plate: true },
    { materialId: "cola", unitId: "kg", perPiece: 0.01, step: "montagem", plate: false },
  ],
  steps: [{ name: "corte" }, { name: "montagem" }],
  stageMinutes: { montagem: 2 },
  thicknessMm: 3,
  piecesPerPlate: 33,
  minutesPerCut: 57,
};
/** No editor, os minutos antigos da montagem viram o parâmetro "Tempo da etapa". */
const route = {
  partId: "",
  quantity: 1,
  steps: [step("corte"), step("montagem", 2)],
  thicknessMm: 3,
  piecesPerPlate: 33,
  minutesPerCut: 57,
};
const editor: EditablePart = {
  route,
  lines: [
    { key: 1, materialId: "pintada", unitId: "pl", perPiece: "", step: "", plate: true, yields: false },
    { key: 2, materialId: "cola", unitId: "kg", perPiece: "0,01", step: "montagem", plate: false, yields: false },
  ],
};
const sent = (sheet: EditablePart) => JSON.parse(toJson(toPartSheet(sheet))) as unknown;

describe("ficha da peça no editor", () => {
  test("começa com um insumo em branco e sem etapas, com o roteiro de uma peça", () => {
    expect(firstPart()).toEqual({
      route: { partId: "", quantity: 1, steps: [] },
      lines: [{ key: 1, materialId: "", unitId: "", perPiece: "1", step: "", plate: false, yields: false }],
    });
  });

  test("abre a versão publicada com a quantidade por peça em texto e a placa sem quantidade", () => {
    expect(editPart(published)).toEqual({
      route,
      lines: [
        { key: 1, materialId: "pintada", unitId: "pl", perPiece: "", step: "", plate: true, yields: false },
        { key: 2, materialId: "cola", unitId: "kg", perPiece: "0.01", step: "montagem", plate: false, yields: false },
      ],
    });
    const sectors = [{ id: "mont", name: "Montagem", cutting: false, parameters: [] }];
    const bare = editPart(
      { inputs: [{ materialId: "cola", unitId: "kg", perPiece: 1 }], steps: [{ name: "montagem" }] },
      sectors,
    );
    expect(bare).toEqual({
      route: { partId: "", quantity: 1, steps: [{ ...step("montagem"), sectorId: "mont" }] },
      lines: [{ key: 1, materialId: "cola", unitId: "kg", perPiece: "1", step: "", plate: false, yields: false }],
    });
  });

  test("envia a quantidade por peça como número JSON exato; a placa vai sem quantidade e o padrão sem etapa", () => {
    expect(sent(editor)).toEqual({
      inputs: [
        { materialId: "pintada", unitId: "pl", plate: true },
        { materialId: "cola", unitId: "kg", perPiece: 0.01, step: "montagem" },
      ],
      steps: [step("corte"), step("montagem", 2)],
      thicknessMm: 3,
      piecesPerPlate: 33,
      minutesPerCut: 57,
    });
    expect(toJson(toPartSheet(editor))).toContain('"perPiece":0.01');
    const plain = { ...editor, route: { partId: "", quantity: 1, steps: [step("montagem")], piecesPerCut: 66 } };
    expect(sent({ ...plain, lines: [editor.lines[1]] })).toEqual({
      inputs: [{ materialId: "cola", unitId: "kg", perPiece: 0.01, step: "montagem" }],
      steps: [step("montagem")],
    });
  });

  test("o insumo por rendimento abre e envia quantas peças 1 unidade rende e de quantas em quantas sai, sem quantidade", () => {
    const input = { materialId: "mdf", unitId: "pl", piecesPerUnit: 237, unitsPerCycle: 2 };
    const opened = editPart({ inputs: [{ ...input, perPiece: null, step: null }], steps: [{ name: "corte" }] });
    expect(opened.lines).toEqual([{ ...input, key: 1, perPiece: "", step: "", plate: false, yields: true }]);
    expect(sent(opened)).toEqual({ inputs: [input], steps: [step("corte")] });
    const single = { ...opened, lines: [{ ...opened.lines[0], unitsPerCycle: undefined, step: "corte" }] };
    expect(sent(single)).toMatchObject({
      inputs: [{ materialId: "mdf", unitId: "pl", piecesPerUnit: 237, step: "corte" }],
    });
    expect(toJson(toPartSheet(single))).not.toContain("unitsPerCycle");
  });

  test("recusa o rendimento vazio antes de enviar; na placa do corte ele não vale", () => {
    const line = { ...editor.lines[1], yields: true, piecesPerUnit: undefined };
    expect(() => toPartSheet({ ...editor, lines: [editor.lines[0], line] })).toThrow(
      "Insumo 2: informe quantas peças 1 unidade rende, de 1 a 100.000.",
    );
    const plate = { ...editor.lines[0], yields: true, piecesPerUnit: 9, unitsPerCycle: 3 };
    expect(sent({ ...editor, lines: [plate] })).toMatchObject({
      inputs: [{ materialId: "pintada", unitId: "pl", plate: true }],
    });
    expect(toJson(toPartSheet({ ...editor, lines: [plate] }))).not.toContain("piecesPerUnit");
  });

  test("o cartão da etapa descreve o insumo pela quantidade, pela placa ou pelo rendimento", () => {
    const item = (id: string, code: string, name: string) => ({ id, value: { code, name, active: true } });
    const all = {
      material: [item("pintada", "PBP", "Placa pintada"), item("cola", "COLA", "Cola"), item("mdf", "MDF", "MDF cru")],
      unit: [item("pl", "PL", "Placa"), item("kg", "KG", "Quilo")],
    } as unknown as Catalog;
    const mdf = { ...editor.lines[1], key: 3, materialId: "mdf", unitId: "pl", yields: true, piecesPerUnit: 1700 };
    const at = (line: object) =>
      inputsAt({ ...editor, lines: [...editor.lines, { ...mdf, ...line }] }, all, "montagem");
    expect(at({})).toEqual(["Cola · 0,01 KG por peça", "MDF cru · 1 PL a cada 1.700 peças"]);
    expect(at({ unitsPerCycle: 2 })[1]).toBe("MDF cru · 1 PL a cada 1.700 peças, de 2 em 2");
    expect(at({ piecesPerUnit: 1, unitsPerCycle: 1 })[1]).toBe("MDF cru · 1 PL a cada 1 peça");
    expect(at({ piecesPerUnit: undefined })[1]).toBe("MDF cru · rendimento a informar");
    expect(inputsAt(editor, all, "corte")).toEqual(["Placa pintada · placa do corte"]);
  });

  test("recusa a quantidade por peça fora do formato antes de enviar", () => {
    for (const perPiece of ["0", "", "-1", "abc"]) {
      const lines = [editor.lines[0], { ...editor.lines[1], perPiece }];
      expect(() => toPartSheet({ ...editor, lines })).toThrow(
        "Insumo 2: informe a quantidade por peça com até 12 dígitos inteiros e 4 casas decimais.",
      );
    }
  });

  /**
   * ADR 0016: o salvo com mais de duas casas abre arredondado meio para cima; o digitado com mais casas para na tela. A
   * quantidade por peça tem quatro casas (ADR 0018).
   */
  test("a ficha da peça abre com duas casas, quatro na quantidade por peça, e recusa antes de enviar o número com mais casas", () => {
    const precise = {
      ...published,
      inputs: [published.inputs[0], { ...published.inputs[1], perPiece: 0.00375 }],
      stageMinutes: { montagem: 0.666667 },
      thicknessMm: 2.125,
      minutesPerCut: 57.005,
    };
    const opened = editPart(precise);
    expect(opened.route).toEqual({
      ...route,
      steps: [step("corte"), step("montagem", 0.67)],
      thicknessMm: 2.13,
      minutesPerCut: 57.01,
    });
    expect(opened.lines[1].perPiece).toBe("0.0038");
    const typed = "Informe no máximo 2 casas decimais.";
    for (const perPiece of ["0,00375", "1.0000001"]) {
      const lines = [editor.lines[0], { ...editor.lines[1], perPiece }];
      expect(() => toPartSheet({ ...editor, lines })).toThrow("Informe no máximo 4 casas decimais.");
    }
    const painted = [editor.lines[0], { ...editor.lines[1], perPiece: "0,0037" }];
    expect(toJson(toPartSheet({ ...editor, lines: painted }))).toContain('"perPiece":0.0037');
    expect(() => toPartSheet({ ...editor, route: { ...route, thicknessMm: 2.125 } })).toThrow(typed);
    expect(() => toPartSheet({ ...editor, route: { ...route, steps: [step("montagem", 0.001)] } })).toThrow(typed);
  });

  test("Consumido em, sem escolha, é a etapa de corte para a placa e a primeira etapa para os demais", () => {
    const steps = ["lixamento", "Corte a laser", "montagem"].map((name) => ({ name }));
    expect(consumedAt(editor.lines[0], steps)).toBe("Corte a laser");
    expect(consumedAt({ ...editor.lines[1], step: "" }, steps)).toBe("lixamento");
    expect(consumedAt(editor.lines[1], steps)).toBe("montagem");
    expect(consumedAt(editor.lines[0], [{ name: "lixamento" }])).toBe("lixamento");
    expect(consumedAt(editor.lines[0], [])).toBe("");
  });

  test("tirar do roteiro a etapa escolhida em Consumido em volta o insumo ao padrão", () => {
    const next = withPartRoute(editor, { ...route, steps: [step("corte")] });
    expect(next.route.steps).toEqual([step("corte")]);
    expect(next.lines.map((line) => line.step)).toEqual(["", ""]);
    expect(withPartRoute(editor, route).lines).toEqual(editor.lines);
  });
});
