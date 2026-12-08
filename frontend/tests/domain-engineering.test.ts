import { describe, expect, test } from "vitest";
import {
  blankValue,
  emptyCatalog,
  formKinds,
  formLabels,
  itemsOf,
  kindLabels,
  kinds,
  matches,
  outputMaterials,
  storedKind,
  withClassification,
  type Catalog,
  type Item,
  type ItemValue,
  type Kind,
} from "../packages/engineering/src/domain/catalog";
import {
  cutCapacity,
  cuttingMinutesPerKit,
  cuttingStep,
  isCuttingName,
} from "../packages/engineering/src/domain/cutting";
import {
  cuttingPieces,
  laserRows,
  totalMinutes,
  validLot,
  type LaserPiece,
} from "../packages/engineering/src/domain/laserPlan";
import {
  blankMaterial,
  blankPiece,
  editPublishedSheet,
  firstSheet,
  frozenPart,
  isRouted,
  lineRoute,
  pieceRoute,
  standardSteps,
  toSheet,
  withSteps,
  type Snapshot,
} from "../packages/engineering/src/domain/sheet";
import { JsonDecimal } from "../packages/shared/src/domain/decimal";

const item = (id: string, kind: Kind, value: Partial<ItemValue>): Item => ({
  id,
  kind,
  value: { ...blankValue(), code: id.toUpperCase(), name: id, ...value },
});

describe("catálogo", () => {
  test("rótulos, tipos e valores iniciais", () => {
    expect(kindLabels).toEqual({
      category: "Família do material",
      unit: "Unidade",
      material: "Material (matéria-prima ou subproduto)",
      product: "Produto",
      part: "Peça",
    });
    expect(kinds).toEqual(["category", "unit", "material", "product", "part"]);
    expect(formLabels).toEqual({
      category: "Família do material",
      unit: "Unidade",
      material: "Matéria-prima",
      subproduct: "Subproduto",
      product: "Produto",
      part: "Peça",
    });
    expect(formKinds).toEqual(["category", "unit", "material", "subproduct", "product", "part"]);
    expect(blankValue()).toStrictEqual({ code: "", name: "", active: true, dimension: "" });
    expect(emptyCatalog()).toStrictEqual({ category: [], unit: [], material: [], product: [], part: [] });
    expect(storedKind("subproduct")).toBe("material");
    expect(storedKind("part")).toBe("part");
  });

  test("destinos de produção exigem material ativo com unidade ativa", () => {
    const kg = item("u1", "unit", { code: "KG" });
    const catalog: Catalog = {
      ...emptyCatalog(),
      unit: [kg, item("u2", "unit", { code: "L", active: false }), item("u3", "unit", { code: "PC" })],
      material: [
        item("m1", "material", { unitId: "u1" }),
        item("m2", "material", { unitId: "u1", active: false }),
        item("m3", "material", { unitId: "u2" }),
        item("m4", "material", { unitId: "u9" }),
        item("m5", "material", { unitId: "u3" }),
      ],
    };
    expect(outputMaterials(catalog)).toEqual([
      { item: catalog.material[0], unitCode: "KG" },
      { item: catalog.material[4], unitCode: "PC" },
    ]);
  });

  test("itens por tipo do formulário", () => {
    const raw = item("m1", "material", {});
    const sub = item("m2", "material", { isSubproduct: true });
    const declared = item("m3", "material", { isSubproduct: false });
    const product = item("p1", "product", {});
    const catalog: Catalog = { ...emptyCatalog(), material: [raw, sub, declared], product: [product] };
    expect(itemsOf(catalog, "material")).toEqual([raw, declared]);
    expect(itemsOf(catalog, "subproduct")).toEqual([sub]);
    expect(itemsOf(catalog, "product")).toEqual([product]);
    expect(itemsOf(catalog, "part")).toEqual([]);
  });

  test("a classificação só acompanha materiais", () => {
    const value = { ...blankValue(), code: "X", isSubproduct: true };
    expect(withClassification("material", value)).toStrictEqual({ ...value, isSubproduct: false });
    expect(withClassification("subproduct", { ...value, isSubproduct: false })).toStrictEqual(value);
    expect(withClassification("product", value)).toStrictEqual({ code: "X", name: "", active: true, dimension: "" });
  });

  test("busca por código e nome sem diferenciar maiúsculas", () => {
    const chapa = item("ab1", "material", { name: "Chapa" });
    expect(matches(chapa, "Chapa")).toBe(true);
    expect(matches(chapa, "AB1 CHAPA")).toBe(true);
    expect(matches(chapa, "1 c")).toBe(true);
    expect(matches(chapa, "ab1chapa")).toBe(false);
    expect(matches(chapa, "")).toBe(true);
  });
});

describe("corte", () => {
  test("etapa de corte pelo nome ou a primeira do roteiro", () => {
    expect(cuttingStep(["lixa", "Laser", "corte"])).toBe("Laser");
    expect(cuttingStep(["lixa", "pintura"])).toBe("lixa");
    expect(cuttingStep([])).toBeUndefined();
    expect(isCuttingName("Recorte")).toBe(true);
    expect(isCuttingName("LASER")).toBe(true);
    expect(isCuttingName("pintura")).toBe(false);
  });

  test("capacidade do corte", () => {
    expect(cutCapacity({ quantity: 1, piecesPerPlate: 3, piecesPerCut: 9 })).toBe(6);
    expect(cutCapacity({ quantity: 1, piecesPerPlate: 0, piecesPerCut: 5 })).toBe(5);
    expect(cutCapacity({ quantity: 1, piecesPerPlate: null, piecesPerCut: null })).toBeUndefined();
    expect(cutCapacity({ quantity: 1 })).toBeUndefined();
  });

  test("minutos por kit só na etapa de corte com rendimento e tempo", () => {
    const piece = { quantity: 3, minutesPerCut: 10, piecesPerPlate: 2, steps: ["lixa", "corte"] };
    expect(cuttingMinutesPerKit(piece, "corte")).toBe(7.5);
    expect(cuttingMinutesPerKit(piece, "lixa")).toBeUndefined();
    expect(cuttingMinutesPerKit({ ...piece, minutesPerCut: null }, "corte")).toBeUndefined();
    expect(cuttingMinutesPerKit({ ...piece, piecesPerPlate: null }, "corte")).toBeUndefined();
  });
});

describe("plano do laser", () => {
  const piece = (name: string, patch: Partial<LaserPiece>): LaserPiece => ({ name, quantity: 2, ...patch });

  test("peças com corte no roteiro ou com parâmetros", () => {
    const pieces = [
      piece("sem roteiro", {}),
      piece("pintura", { steps: ["pintura"] }),
      piece("corte", { steps: ["corte", "pintura"] }),
      piece("tempo", { steps: ["pintura"], minutesPerCut: 5 }),
      piece("placa zero", { steps: ["pintura"], piecesPerPlate: 0 }),
      piece("por corte", { steps: ["pintura"], piecesPerCut: 4 }),
      piece("nulos", { steps: ["pintura"], minutesPerCut: null, piecesPerPlate: null, piecesPerCut: null }),
    ];
    expect(cuttingPieces(pieces).map((p) => p.name)).toEqual([
      "sem roteiro",
      "corte",
      "tempo",
      "placa zero",
      "por corte",
    ]);
  });

  test("cortes completos por peça e minutos totais", () => {
    const pieces = [
      piece("a", { quantity: 3, piecesPerPlate: 2, minutesPerCut: 1.5 }),
      piece("b", { quantity: 4, piecesPerCut: 4 }),
      piece("c", { steps: ["corte"] }),
    ];
    const rows = laserRows(pieces, 3);
    expect(rows).toEqual([
      { piece: pieces[0], perCut: 4, required: 9n, cuts: 3n, minutes: 4.5 },
      { piece: pieces[1], perCut: 4, required: 12n, cuts: 3n, minutes: null },
      { piece: pieces[2], perCut: undefined, required: 6n, cuts: null, minutes: null },
    ]);
    expect(laserRows([piece("d", { piecesPerCut: 4, minutesPerCut: 2 })], 2)[0]).toMatchObject({
      cuts: 1n,
      minutes: 2,
    });
    expect(laserRows([piece("e", { minutesPerCut: 3 })], 2)[0]).toMatchObject({ cuts: null, minutes: null });
    expect(totalMinutes(rows)).toBeNull();
    expect(totalMinutes([rows[0], { ...rows[1], minutes: 2 }])).toBe(6.5);
    expect(totalMinutes([])).toBe(0);
  });

  test("lote válido entre 1 e o maior inteiro do contrato", () => {
    expect(validLot("1")).toBe(1);
    expect(validLot("2147483647")).toBe(2147483647);
    expect(validLot("2147483648")).toBeNull();
    expect(validLot("0")).toBeNull();
    expect(validLot("-1")).toBeNull();
    expect(validLot("1.5")).toBeNull();
    expect(validLot("abc")).toBeNull();
  });
});

describe("ficha técnica", () => {
  test("valores iniciais", () => {
    expect(standardSteps).toEqual(["corte", "lixamento", "pintura", "montagem"]);
    expect(blankPiece()).toStrictEqual({ partId: "", quantity: 1, steps: [] });
    expect(blankMaterial()).toStrictEqual({ materialId: "", quantity: "1", unitId: "" });
    expect(firstSheet()).toStrictEqual({ lines: [{ key: 1, item: { partId: "", quantity: 1, steps: [] } }] });
  });

  test("ficha publicada vira editor com peças por placa", () => {
    const sheet = {
      output: { materialId: "m9", unitId: "u9" },
      pieces: [
        { partId: "a", quantity: 1, steps: [], piecesPerCut: 4 },
        { partId: "b", quantity: 1, steps: [], piecesPerCut: 3 },
        { partId: "c", quantity: 1, steps: [], piecesPerPlate: 5, piecesPerCut: 4 },
        { partId: "d", quantity: 1, steps: ["corte"] },
      ],
      materials: [{ materialId: "m1", quantity: 0.1, unitId: "u1" }],
    };
    const before = structuredClone(sheet);
    expect(editPublishedSheet(sheet)).toStrictEqual({
      output: { materialId: "m9", unitId: "u9" },
      lines: [
        { key: 1, item: { partId: "a", quantity: 1, steps: [], piecesPerPlate: 2 } },
        { key: 2, item: { partId: "b", quantity: 1, steps: [] } },
        { key: 3, item: { partId: "c", quantity: 1, steps: [], piecesPerPlate: 5 } },
        { key: 4, item: { partId: "d", quantity: 1, steps: ["corte"] } },
        { key: 5, item: { materialId: "m1", quantity: "0.1", unitId: "u1" } },
      ],
    });
    expect(sheet).toEqual(before);
  });

  test("editor volta agrupado por tipo com decimais exatos", () => {
    const piece = { partId: "a", quantity: 2, steps: ["corte"] };
    const editor = {
      output: null,
      lines: [
        { key: 1, item: { materialId: "m1", quantity: " 0,5 ", unitId: "u1" } },
        { key: 2, item: piece },
      ],
    };
    expect(toSheet(editor)).toEqual({
      pieces: [piece],
      materials: [{ materialId: "m1", quantity: new JsonDecimal("0.5"), unitId: "u1" }],
      output: null,
    });
    const zero = { lines: [{ key: 1, item: { materialId: "m1", quantity: "0", unitId: "u1" } }] };
    expect(() => toSheet(zero)).toThrow(
      new Error("Informe a quantidade de material com até 12 dígitos inteiros e 6 casas decimais."),
    );
  });

  test("trocar etapas descarta minutos de etapas removidas", () => {
    const piece = { partId: "p", quantity: 1, steps: ["a", "b"], stageMinutes: { a: 1, b: 2 } };
    expect(withSteps(piece, ["b", "c"])).toStrictEqual({ ...piece, steps: ["b", "c"], stageMinutes: { b: 2 } });
    expect(withSteps({ partId: "p", quantity: 1, steps: [] }, ["a"])).toStrictEqual({
      partId: "p",
      quantity: 1,
      steps: ["a"],
      stageMinutes: {},
    });
  });

  test("a linha sem roteiro segue a ficha da peça; a antiga que perde as etapas também", () => {
    const old = { partId: "p", quantity: 2, steps: ["corte"], piecesPerPlate: 4, minutesPerCut: 3, stageMinutes: {} };
    expect([isRouted(old), isRouted(blankPiece())]).toEqual([true, false]);
    expect(lineRoute(old)).toBe(old);
    expect(lineRoute({ ...old, steps: [] })).toStrictEqual({ partId: "p", quantity: 2, steps: [] });
  });

  test("o roteiro e o corte da peça vêm da ficha congelada na versão ou, no formato antigo, da linha", () => {
    const part = item("chale", "part", {});
    const sheet = { inputs: [], steps: ["Corte Laser", "Limpeza"], stageMinutes: { Limpeza: 1 }, thicknessMm: 2.5 };
    const frozen = { version: 3, snapshot: { part, sheet: { ...sheet, piecesPerPlate: 33, minutesPerCut: 60 } } };
    const old = { partId: "casa", quantity: 2, steps: ["corte"], piecesPerCut: 98, minutesPerCut: 57 };
    const view = { partSheets: [frozen] } as unknown as Snapshot;
    const line = { partId: "chale", quantity: 1, steps: [] };
    expect(frozenPart(view, line)).toBe(frozen);
    expect(pieceRoute(view, line)).toStrictEqual({
      quantity: 1,
      steps: ["Corte Laser", "Limpeza"],
      thicknessMm: 2.5,
      piecesPerPlate: 33,
      minutesPerCut: 60,
    });
    expect(pieceRoute(view, old)).toBe(old);
    expect(pieceRoute({} as Snapshot, line)).toBe(line);
    expect(frozenPart({} as Snapshot, line)).toBeUndefined();
  });
});
