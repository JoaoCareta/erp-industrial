import { describe, expect, test } from "vitest";
import { toJson } from "../packages/shared/src/api/http";
import { missingText } from "../packages/costs/src/domain/unitCost";
import {
  editSubproduct,
  firstSubproduct,
  toSubproductSheet,
  withSubproductSteps,
  type EditableSubproduct,
} from "../packages/engineering/src/domain/subproduct";

/** A placa branca pintada do plano: 1 PL de placa crua e 0,15 L de tinta, com 10 minutos de pintura por placa. */
const published = {
  materials: [
    { materialId: "mdf", unitId: "pl", perUnit: 1 },
    { materialId: "tinta", unitId: "l", perUnit: 0.15 },
  ],
  steps: ["pintura"],
  stageMinutes: { pintura: 10 },
};
const editor: EditableSubproduct = {
  lines: [{ key: 1, materialId: "tinta", unitId: "l", perUnit: "0,15" }],
  steps: ["lixamento", "pintura"],
  minutes: { pintura: "7.5", lixamento: " ", corte: "3" },
};
const sent = (sheet: EditableSubproduct) => JSON.parse(toJson(toSubproductSheet(sheet))) as unknown;

describe("ficha do subproduto no editor", () => {
  test("começa com uma matéria-prima em branco e sem etapas", () => {
    expect(firstSubproduct()).toEqual({
      lines: [{ key: 1, materialId: "", unitId: "", perUnit: "1" }],
      steps: [],
      minutes: {},
    });
  });

  test("abre a versão publicada com quantidades e minutos em texto", () => {
    expect(editSubproduct(published)).toEqual({
      lines: [
        { key: 1, materialId: "mdf", unitId: "pl", perUnit: "1" },
        { key: 2, materialId: "tinta", unitId: "l", perUnit: "0.15" },
      ],
      steps: ["pintura"],
      minutes: { pintura: "10" },
    });
    expect(editSubproduct({ ...published, stageMinutes: undefined }).minutes).toEqual({});
  });

  test("envia quantidade e minutos como número JSON exato; a etapa sem minutos fica de fora e conta zero", () => {
    expect(sent(editor)).toEqual({
      materials: [{ materialId: "tinta", unitId: "l", perUnit: 0.15 }],
      steps: ["lixamento", "pintura"],
      stageMinutes: { pintura: 7.5 },
    });
    expect(toJson(toSubproductSheet(editor))).toContain('"perUnit":0.15');
    expect(sent({ ...editor, minutes: { pintura: "0" } })).toMatchObject({ stageMinutes: { pintura: 0 } });
  });

  test("recusa quantidade ou minutos fora do formato antes de enviar", () => {
    const line = editor.lines[0];
    for (const perUnit of ["0", "", "-1", "1.0000001", "abc"]) {
      const lines = [
        { ...line, key: 1, perUnit: "1" },
        { ...line, key: 2, perUnit },
      ];
      expect(() => toSubproductSheet({ ...editor, lines })).toThrow(
        "Matéria-prima 2: informe a quantidade por unidade com até 12 dígitos inteiros e 6 casas decimais.",
      );
    }
    for (const minutes of ["-1", "1.0000001", "dez"]) {
      expect(() => toSubproductSheet({ ...editor, minutes: { pintura: minutes } })).toThrow(
        "Minutos por unidade em pintura: informe um número com até 6 casas decimais.",
      );
    }
  });

  test("tirar uma etapa do roteiro descarta os minutos dela", () => {
    expect(withSubproductSteps(editor, ["pintura"])).toEqual({
      ...editor,
      steps: ["pintura"],
      minutes: { pintura: "7.5" },
    });
    expect(withSubproductSteps(editor, [])).toEqual({ ...editor, steps: [], minutes: {} });
  });
});

describe("custo por unidade", () => {
  test("diz o que falta para calcular, preços antes das etapas", () => {
    expect(missingText([])).toBe("");
    expect(missingText([{ gap: "price", name: "Primer" }])).toBe("Custo indeterminado: falta o preço de Primer.");
    expect(
      missingText([
        { gap: "price", name: "Primer" },
        { gap: "rate", name: "Pintura" },
      ]),
    ).toBe("Custo indeterminado: falta o preço de Primer e o R$/hora de Pintura.");
    expect(
      missingText([
        { gap: "price", name: "Primer" },
        { gap: "price", name: "Verniz" },
        { gap: "rate", name: "Pintura" },
      ]),
    ).toBe("Custo indeterminado: falta o preço de Primer, o preço de Verniz e o R$/hora de Pintura.");
  });
});
