import { describe, expect, test } from "vitest";
import { toJson } from "../packages/shared/src/api/http";
import { blankValue } from "../packages/engineering/src/domain/catalog";
import { eachText, unitWords } from "../packages/engineering/src/domain/cycle";
import { missingText } from "../packages/costs/src/domain/unitCost";
import {
  editIntermediateProduct,
  firstIntermediateProduct,
  toIntermediateProductSheet,
  type EditableIntermediateProduct,
  type PublishedIntermediateProduct,
} from "../packages/engineering/src/domain/intermediateProduct";

/** A placa branca pintada do plano: 1 PL de placa crua e 0,15 L de tinta, com 10 minutos de pintura por placa. */
const published = {
  materials: [
    { materialId: "mdf", unitId: "pl", perUnit: 1 },
    { materialId: "tinta", unitId: "l", perUnit: 0.15 },
  ],
  steps: ["pintura"],
  stageMinutes: { pintura: 10 },
};
const pintura = (minutes: number) => ({
  name: "pintura",
  sectorId: "pint",
  parameters: [{ kind: "time" as const, name: "Tempo da etapa", minutes }],
});
const editor: EditableIntermediateProduct = {
  lines: [{ key: 1, materialId: "tinta", unitId: "l", perUnit: "0,15", step: "", yields: false }],
  steps: [{ name: "lixamento", sectorId: null, parameters: [] }, pintura(7.5)],
};
const sent = (sheet: EditableIntermediateProduct) => JSON.parse(toJson(toIntermediateProductSheet(sheet))) as unknown;

describe("ficha do produto intermediário no editor", () => {
  test("começa com um insumo em branco e sem etapas", () => {
    expect(firstIntermediateProduct()).toEqual({
      lines: [{ key: 1, materialId: "", unitId: "", perUnit: "1", step: "", yields: false }],
      steps: [],
    });
  });

  test("abre a versão publicada com quantidades em texto e os minutos antigos como Tempo da etapa, com o setor pelo nome", () => {
    expect(editIntermediateProduct(published, [{ id: "pint", name: "Pintura", parameters: [] }])).toEqual({
      lines: [
        { key: 1, materialId: "mdf", unitId: "pl", perUnit: "1", step: "", yields: false },
        { key: 2, materialId: "tinta", unitId: "l", perUnit: "0.15", step: "", yields: false },
      ],
      steps: [pintura(10)],
    });
    expect(editIntermediateProduct({ ...published, stageMinutes: undefined }).steps).toEqual([
      { name: "pintura", sectorId: null, parameters: [] },
    ]);
  });

  test("envia a quantidade como número JSON exato e o tempo nos parâmetros da etapa", () => {
    expect(sent(editor)).toEqual({
      materials: [{ materialId: "tinta", unitId: "l", perUnit: 0.15 }],
      steps: editor.steps,
    });
    expect(toJson(toIntermediateProductSheet(editor))).toContain('"perUnit":0.15');
  });

  test("recusa quantidade fora do formato antes de enviar", () => {
    const line = editor.lines[0];
    for (const perUnit of ["0", "", "-1", "abc"]) {
      const lines = [
        { ...line, key: 1, perUnit: "1" },
        { ...line, key: 2, perUnit },
      ];
      expect(() => toIntermediateProductSheet({ ...editor, lines })).toThrow(
        "Insumo 2: informe a quantidade por unidade com até 12 dígitos inteiros e 4 casas decimais.",
      );
    }
  });

  /** "1 GL rende 270 placas": o rendimento vai e volta como foi digitado, no lugar da quantidade por unidade. */
  test("o rendimento grava as unidades que 1 unidade rende, sem quantidade, e recusa o vazio", () => {
    const line = { key: 1, materialId: "tinta", unitId: "gl", perUnit: "1", step: "", yields: true, unitsYielded: 270 };
    const saved = sent({ ...editor, lines: [line] }) as PublishedIntermediateProduct;
    expect(saved.materials).toEqual([{ materialId: "tinta", unitId: "gl", unitsYielded: 270 }]);
    // O servidor devolve a chave que não foi digitada como nula.
    const stored = { ...saved, materials: [{ ...saved.materials[0], perUnit: null }] };
    expect(editIntermediateProduct(stored).lines).toEqual([{ ...line, perUnit: "" }]);
    expect(() => toIntermediateProductSheet({ ...editor, lines: [{ ...line, unitsYielded: undefined }] })).toThrow(
      "Insumo 1: informe quantas unidades do produto intermediário 1 unidade rende, de 1 a 100.000.",
    );
  });

  test("a conta ao lado não zera nem dobra com o rendimento grande", () => {
    const each = (units: number) => eachText(1 / units, "GL", "placa");
    expect([270, 1000, 3000, 20_000, 100_000].map(each)).toEqual([
      "0,0037 GL por placa",
      "0,001 GL por placa",
      "0,00033 GL por placa",
      "0,00005 GL por placa",
      "0,00001 GL por placa",
    ]);
  });

  test("a unidade do produto intermediário sai em palavras no rendimento; a de plural incerto, pelo código", () => {
    const unit = (code: string, name: string) => ({
      id: code,
      kind: "unit" as const,
      value: { ...blankValue(), code, name },
    });
    expect(unitWords(unit("PL", "Placa"))).toEqual(["placa", "placas"]);
    expect(unitWords(unit("L", "Litro"))).toEqual(["litro", "litros"]);
    for (const name of ["Galão", "Metro quadrado", "Par", "M²"]) expect(unitWords(unit("X", name))).toEqual(["X", "X"]);
    expect(unitWords(undefined)).toEqual(["unidade", "unidades"]);
  });

  /**
   * ADR 0016: o salvo com mais de duas casas abre arredondado meio para cima; o digitado com mais casas para na tela. A
   * quantidade por unidade tem quatro casas (ADR 0018: 1 GL de tinta para 270 placas, 0,0037 GL por placa).
   */
  test("a ficha do produto intermediário abre com duas casas, quatro na quantidade por unidade, e recusa antes de enviar o número com mais casas", () => {
    const precise = { ...published, materials: [{ materialId: "tinta", unitId: "l", perUnit: 0.00375 }] };
    const opened = editIntermediateProduct({ ...precise, stageMinutes: { pintura: 1.005 } }, [
      { id: "pint", name: "Pintura", parameters: [] },
    ]);
    expect(opened).toEqual({
      lines: [{ key: 1, materialId: "tinta", unitId: "l", perUnit: "0.0038", step: "", yields: false }],
      steps: [pintura(1.01)],
    });
    const typed = "Informe no máximo 2 casas decimais.";
    const perUnit = (text: string) => ({ ...editor, lines: [{ ...editor.lines[0], perUnit: text }] });
    expect(() => toIntermediateProductSheet(perUnit("0,00375"))).toThrow("Informe no máximo 4 casas decimais.");
    expect(toJson(toIntermediateProductSheet(perUnit("0,0037")))).toContain('"perUnit":0.0037');
    expect(() => toIntermediateProductSheet({ ...editor, steps: [pintura(7.125)] })).toThrow(typed);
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
  test("o preço em unidade diferente da ficha diz que falta o preço na unidade dela", () => {
    expect(
      missingText([
        { gap: "unit", name: "Tinta branca" },
        { gap: "rate", name: "Pintura" },
      ]),
    ).toBe("Custo indeterminado: falta o preço de Tinta branca na unidade da ficha e o R$/hora de Pintura.");
  });
});
