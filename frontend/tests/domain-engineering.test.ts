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
import { outsideSector, withField, withSector } from "../packages/engineering/src/domain/sectorFields";
import { hasUntypedNumber } from "../packages/engineering/src/domain/typedRoute";
import { cycleStages, validLot, type CyclePiece } from "../packages/engineering/src/domain/cyclePlan";
import {
  blankMaterial,
  blankPiece,
  editPublishedSheet,
  firstSheet,
  materialTotals,
  normalizeSteps,
  requireSectors,
  frozenPart,
  isRouted,
  lineRoute,
  pieceRoute,
  stepName,
  toSheet,
  type Snapshot,
} from "../packages/engineering/src/domain/sheet";
import { JsonDecimal } from "../packages/shared/src/domain/decimal";

const steps = (...names: string[]) => names.map((name) => ({ name }));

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

describe("campos do setor na etapa", () => {
  const color = { kind: "info", name: "Cor" } as const;
  const coats = { kind: "number", name: "Demãos" } as const;
  const laser = { id: "laser", name: "Laser", cutting: true, parameters: [color] };
  const paint = { id: "pintura", name: "Pintura", cutting: false, parameters: [color, coats] };

  test("o valor do campo entra no lugar do anterior e o campo vazio sai da etapa", () => {
    const old = { kind: "time", name: "Velho", minutes: 2 } as const;
    const step = { name: "Pintura", parameters: [old] };
    const colored = withField(step, color, { text: "Azul" });
    expect(colored.parameters).toEqual([old, { kind: "info", name: "Cor", text: "Azul" }]);
    expect(withField(colored, color, { text: "Verde" }).parameters).toEqual([old, { ...color, text: "Verde" }]);
    expect(withField(colored, color, undefined).parameters).toEqual([old]);
    expect(withField(step, coats, undefined)).toBe(step);
    expect(outsideSector(colored, paint)).toEqual([old]);
    expect(outsideSector(colored, undefined)).toEqual(colored.parameters);
  });

  test("a etapa nova, ainda sem parâmetros gravados, recebe o primeiro campo e não tem nada fora do setor", () => {
    const fresh = { name: "Pintura" };
    expect(withField(fresh, coats, { value: 2 }).parameters).toEqual([{ kind: "number", name: "Demãos", value: 2 }]);
    expect(outsideSector(fresh, paint)).toEqual([]);
  });

  test("a etapa leva a marca de corte do setor escolhido; o setor fora da lista mantém a gravada", () => {
    const step = { name: "Chapa", sectorId: null, parameters: [] };
    const cut = withSector(step, "laser", [laser, paint]);
    expect(cut).toEqual({ ...step, sectorId: "laser", cutting: true });
    expect(withSector(cut, "pintura", [laser, paint])).toEqual({ ...step, sectorId: "pintura" });
    expect(withSector(cut, "antigo", [paint])).toEqual({ ...step, sectorId: "antigo", cutting: true });
    expect(normalizeSteps([{ name: "Chapa", sectorId: "pintura", cutting: true }], undefined, [paint])).toEqual([
      { name: "Chapa", sectorId: "pintura", parameters: [] },
    ]);
  });
});

describe("corte", () => {
  test("etapa de corte pelo nome ou a primeira do roteiro", () => {
    expect(cuttingStep(steps("lixa", "Laser", "corte"))).toBe("Laser");
    expect(cuttingStep(steps("lixa", "pintura"))).toBe("lixa");
    expect(cuttingStep([])).toBeUndefined();
    // A etapa do setor de corte a laser leva o corte, antes da regra do nome.
    expect(cuttingStep([{ name: "Recorte" }, { name: "Chapa", cutting: true }, { name: "Fresa", cutting: true }])).toBe(
      "Chapa",
    );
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
    const piece = { quantity: 3, minutesPerCut: 10, piecesPerPlate: 2, steps: steps("lixa", "corte") };
    expect(cuttingMinutesPerKit(piece, "corte")).toBe(7.5);
    expect(cuttingMinutesPerKit(piece, "lixa")).toBeUndefined();
    expect(cuttingMinutesPerKit({ ...piece, minutesPerCut: null }, "corte")).toBeUndefined();
    expect(cuttingMinutesPerKit({ ...piece, piecesPerPlate: null }, "corte")).toBeUndefined();
  });
});

describe("planejamento por ciclo", () => {
  const piece = (name: string, patch: Partial<CyclePiece>): CyclePiece => ({ name, quantity: 2, ...patch });
  const time = (minutes: number | undefined, every?: number | null, name = "Tempo") => ({
    kind: "time" as const,
    name,
    minutes,
    every,
  });
  const names = (pieces: CyclePiece[]) =>
    cycleStages(pieces, 1).flatMap((stage) => stage.rows.map((row) => row.piece.name));

  test("o bloco do laser entra com algum campo preenchido, e o corte sem tempo nenhum entra pendente", () => {
    const pieces = [
      piece("sem roteiro", {}),
      piece("pintura", { steps: steps("pintura") }),
      piece("corte", { steps: steps("corte", "pintura") }),
      piece("tempo", { steps: steps("pintura"), minutesPerCut: 5 }),
      piece("placa zero", { steps: steps("pintura"), piecesPerPlate: 0 }),
      piece("por corte", { steps: steps("pintura"), piecesPerCut: 4 }),
      piece("nulos", { steps: steps("pintura"), minutesPerCut: null, piecesPerPlate: null, piecesPerCut: null }),
      // O corte medido por peça já tem o tempo dele, sem ciclo: não é pendência.
      piece("corte por peça", { steps: [{ name: "corte", parameters: [time(2)] }] }),
      piece("corte só com número", { steps: [{ name: "corte", parameters: [{ kind: "number", name: "Furos" }] }] }),
    ];
    expect(names(pieces)).toEqual(["sem roteiro", "corte", "corte só com número", "tempo", "placa zero", "por corte"]);
  });

  test("ciclos completos por peça e o total da etapa, pendente enquanto falta um tempo", () => {
    const pieces = [
      piece("a", { quantity: 3, piecesPerPlate: 2, minutesPerCut: 1.5 }),
      piece("b", { quantity: 4, piecesPerCut: 4 }),
      piece("c", { steps: steps("corte") }),
    ];
    const row = { time: undefined, minutesPerCycle: undefined };
    expect(cycleStages(pieces, 3)).toEqual([
      {
        step: "Corte",
        minutes: null,
        rows: [
          { ...row, piece: pieces[0], perCycle: 4, minutesPerCycle: 1.5, required: 9n, cycles: 3n, minutes: 4.5 },
          { ...row, piece: pieces[1], perCycle: 4, required: 12n, cycles: 3n, minutes: null },
          { ...row, piece: pieces[2], perCycle: undefined, required: 6n, cycles: null, minutes: null },
        ],
      },
    ]);
    const single = (patch: Partial<CyclePiece>) => cycleStages([piece("d", patch)], 2)[0].rows[0];
    expect(single({ piecesPerCut: 4, minutesPerCut: 2 })).toMatchObject({ cycles: 1n, minutes: 2 });
    expect(single({ minutesPerCut: 3 })).toMatchObject({ cycles: null, minutes: null });
    const done = [pieces[0], { ...pieces[1], minutesPerCut: 2 }];
    expect(cycleStages(done, 3)[0].minutes).toBe(10.5);
  });

  test("cada Tempo com a cada é uma linha da etapa dele; duas etapas são dois totais, nunca somados", () => {
    const cut = time(57, 98, "Tempo de corte");
    const dry = time(30, 200, "Secagem");
    const house = piece("Casinha", {
      steps: [
        { name: "Corte", parameters: [cut, time(2), time(5, null), time(3, 1)] },
        { name: "Pintura", parameters: [dry, { kind: "number", name: "Demãos", value: 2 }] },
      ],
    });
    const roof = piece("Telhado", { quantity: 1, steps: [{ name: "corte", parameters: [cut] }] });
    const stages = cycleStages([house, roof], 150);
    // "Corte" e "corte" são a mesma etapa, como no servidor, e fica a primeira grafia.
    expect(stages.map((stage) => [stage.step, stage.minutes])).toEqual([
      ["Corte", 6 * 57],
      ["Pintura", 60],
    ]);
    expect(stages[0].rows).toEqual([
      {
        piece: house,
        time: "Tempo de corte",
        perCycle: 98,
        minutesPerCycle: 57,
        required: 300n,
        cycles: 4n,
        minutes: 228,
      },
      {
        piece: roof,
        time: "Tempo de corte",
        perCycle: 98,
        minutesPerCycle: 57,
        required: 150n,
        cycles: 2n,
        minutes: 114,
      },
    ]);
    expect(stages[1].rows).toMatchObject([{ piece: house, time: "Secagem", required: 300n, cycles: 2n, minutes: 60 }]);
  });

  test("o bloco do laser e o Tempo com a cada na mesma etapa são duas linhas que somam", () => {
    const both = piece("Casinha", {
      piecesPerPlate: 49,
      minutesPerCut: 57,
      steps: [{ name: "Lixa" }, { name: "Corte", cutting: true, parameters: [time(10, 10)] }],
    });
    expect(cycleStages([both], 49)).toMatchObject([
      {
        step: "Corte",
        minutes: 57 + 100,
        rows: [
          { time: undefined, cycles: 1n },
          { time: "Tempo", cycles: 10n },
        ],
      },
    ]);
  });

  test("sem a cada e sem corte não há etapa; o Tempo com a cada e sem minutos fica pendente", () => {
    expect(cycleStages([piece("a", { steps: [{ name: "Montagem", parameters: [time(2)] }] })], 1)).toEqual([]);
    const missing = piece("a", { steps: [{ name: "Forno", parameters: [time(undefined, 200)] }] });
    expect(cycleStages([missing], 1)).toMatchObject([
      { step: "Forno", minutes: null, rows: [{ cycles: 1n, minutes: null }] },
    ]);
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
  const sectors = [
    { id: "pintura", name: "Pintura", cutting: false, parameters: [] },
    { id: "usinagem", name: "Usinagem", cutting: false, parameters: [] },
  ];
  const step = (name: string, sectorId: string | null = null, parameters = []) => ({ name, sectorId, parameters });

  test("valores iniciais", () => {
    expect(blankPiece()).toStrictEqual({ partId: "", quantity: 1, steps: [] });
    expect(blankMaterial()).toStrictEqual({ materialId: "", quantity: "1", unitId: "" });
    expect(firstSheet()).toStrictEqual({
      lines: [{ key: 1, item: { partId: "", quantity: 1, steps: [] } }],
      productSteps: [],
    });
  });

  test("normaliza etapas antigas, leva o tempo para parâmetro e acha o setor pelo nome", () => {
    const furar = { kind: "info" as const, name: "Broca", text: "6 mm" };
    const normalized = normalizeSteps(
      [
        "corte",
        "PINTURA",
        " usinagem ",
        { name: "Furação", sectorId: "usinagem", parameters: [furar] },
        { name: "Solda" },
      ],
      { corte: 0, PINTURA: 2.5, Furação: 1, ausente: 9 },
      sectors,
    );
    expect(normalized).toStrictEqual([
      step("corte"),
      step("PINTURA", "pintura", [{ kind: "time", name: "Tempo da etapa", minutes: 2.5 }] as never),
      step(" usinagem ", "usinagem"),
      step("Furação", "usinagem", [furar, { kind: "time", name: "Tempo da etapa", minutes: 1 }] as never),
      step("Solda"),
    ]);
    expect(normalizeSteps(["Pintura"], undefined, [])).toStrictEqual([step("Pintura")]);
    expect(stepName("corte")).toBe("corte");
    expect(stepName({ name: "Solda" })).toBe("Solda");
  });

  test("ficha publicada vira editor com peças por placa e etapas em registro", () => {
    const sheet = {
      output: { materialId: "m9", unitId: "u9" },
      pieces: [
        { partId: "a", quantity: 1, steps: [], piecesPerCut: 4 },
        { partId: "b", quantity: 1, steps: [], piecesPerCut: 3 },
        { partId: "c", quantity: 1, steps: [], piecesPerPlate: 5, piecesPerCut: 4 },
        { partId: "d", quantity: 1, steps: ["corte", "pintura"], stageMinutes: { pintura: 3 } },
      ],
      materials: [{ materialId: "m1", quantity: 0.1, unitId: "u1" }],
      productSteps: ["Embalagem"],
    };
    const before = structuredClone(sheet);
    // Composição, 6.4: o editor não tem destino da produção; a versão nova de uma ficha antiga com destino sai sem ele.
    expect(editPublishedSheet(sheet, sectors)).toStrictEqual({
      lines: [
        { key: 1, item: { partId: "a", quantity: 1, steps: [], piecesPerPlate: 2 } },
        { key: 2, item: { partId: "b", quantity: 1, steps: [] } },
        { key: 3, item: { partId: "c", quantity: 1, steps: [], piecesPerPlate: 5 } },
        {
          key: 4,
          item: {
            partId: "d",
            quantity: 1,
            steps: [
              step("corte"),
              step("pintura", "pintura", [{ kind: "time", name: "Tempo da etapa", minutes: 3 }] as never),
            ],
          },
        },
        { key: 5, item: { materialId: "m1", quantity: "0.1", unitId: "u1" } },
      ],
      productSteps: [step("Embalagem")],
    });
    expect(sheet).toEqual(before);
    expect(editPublishedSheet({ pieces: [], materials: [] }, sectors).productSteps).toEqual([]);
  });

  test("com parâmetros de corte, os minutos antigos da etapa de corte ficam de fora, como no servidor", () => {
    const time = (minutes: number) => [{ kind: "time", name: "Tempo da etapa", minutes }] as never;
    const legacy = {
      partId: "a",
      quantity: 2,
      steps: ["lixa", "corte", "montagem"],
      stageMinutes: { lixa: 1, corte: 5, montagem: 3 },
    };
    const lines = (piece: object) => editPublishedSheet({ pieces: [piece as never], materials: [] }, []).lines;
    expect(lines({ ...legacy, piecesPerCut: 4, minutesPerCut: 2 })[0].item).toStrictEqual({
      partId: "a",
      quantity: 2,
      minutesPerCut: 2,
      piecesPerPlate: 2,
      steps: [step("lixa", null, time(1)), step("corte"), step("montagem", null, time(3))],
    });
    expect(lines({ ...legacy, piecesPerPlate: 3, minutesPerCut: 2 })[0].item).toMatchObject({
      steps: [step("lixa", null, time(1)), step("corte"), step("montagem", null, time(3))],
    });
    const kept = [step("lixa", null, time(1)), step("corte", null, time(5)), step("montagem", null, time(3))];
    expect(lines({ ...legacy, piecesPerPlate: 3 })[0].item).toMatchObject({ steps: kept });
    expect(lines({ ...legacy, minutesPerCut: 2 })[0].item).toMatchObject({ steps: kept });
  });

  test("editor volta agrupado por tipo com decimais exatos e o roteiro do produto", () => {
    const piece = { partId: "a", quantity: 2, steps: [step("corte")] };
    const editor = {
      productSteps: [step("Embalagem", "pintura")],
      lines: [
        { key: 1, item: { materialId: "m1", quantity: " 0,5 ", unitId: "u1" } },
        { key: 2, item: piece },
      ],
    };
    expect(toSheet(editor)).toEqual({
      pieces: [piece],
      materials: [{ materialId: "m1", quantity: new JsonDecimal("0.5"), unitId: "u1" }],
      productSteps: [step("Embalagem", "pintura")],
    });
    const zero = { productSteps: [], lines: [{ key: 1, item: { materialId: "m1", quantity: "0", unitId: "u1" } }] };
    expect(() => toSheet(zero)).toThrow(
      new Error("Informe a quantidade de material com até 12 dígitos inteiros e 4 casas decimais."),
    );
  });

  /**
   * ADR 0016: o valor salvo com mais de duas casas abre arredondado meio para cima; o digitado com mais casas para na tela.
   * A quantidade de material, do item direto e da etapa, tem quatro casas (ADR 0018).
   */
  test("a ficha abre com duas casas, quatro na quantidade de material, e recusa antes de enviar o número com mais casas", () => {
    const paint = { kind: "material" as const, name: "Tinta", materialId: "m2", unitId: "u2", quantity: 0.00375 };
    const drying = { kind: "time" as const, name: "Secagem", minutes: 1.005 };
    const color = { kind: "info" as const, name: "Cor", text: "Azul" };
    const piece = {
      partId: "a",
      quantity: 3,
      steps: ["corte", "lixa", { name: "pintura", parameters: [paint, drying, color] }],
      stageMinutes: { lixa: 0.666667 },
      thicknessMm: 2.125,
      piecesPerPlate: 33,
      minutesPerCut: 57.125,
    };
    const editor = editPublishedSheet(
      { pieces: [piece], materials: [{ materialId: "m1", quantity: 0.083333, unitId: "u1" }] },
      [],
    );
    expect(editor.lines.map(({ item }) => item)).toStrictEqual([
      {
        partId: "a",
        quantity: 3,
        thicknessMm: 2.13,
        piecesPerPlate: 33,
        minutesPerCut: 57.13,
        steps: [
          step("corte"),
          step("lixa", null, [{ kind: "time", name: "Tempo da etapa", minutes: 0.67 }] as never),
          step("pintura", null, [{ ...paint, quantity: 0.0038 }, { ...drying, minutes: 1.01 }, color] as never),
        ],
      },
      { materialId: "m1", quantity: "0.0833", unitId: "u1" },
    ]);
    expect(toSheet(editor).materials).toEqual([
      { materialId: "m1", quantity: new JsonDecimal("0.0833"), unitId: "u1" },
    ]);
    const typed = new Error("Informe no máximo 2 casas decimais.");
    const sheetQuantity = new Error("Informe no máximo 4 casas decimais.");
    const [line, material] = editor.lines;
    const withPiece = (changed: object) => ({
      ...editor,
      lines: [{ key: 1, item: { ...line.item, ...changed } }, material],
    });
    expect(() => toSheet(withPiece({ thicknessMm: 2.125 }))).toThrow(typed);
    expect(() => toSheet(withPiece({ minutesPerCut: 0.001 }))).toThrow(typed);
    expect(() => toSheet(withPiece({ steps: [step("corte", null, [{ ...drying }] as never)] }))).toThrow(typed);
    expect(() => toSheet({ ...editor, productSteps: [step("Embalagem", null, [paint] as never)] })).toThrow(
      sheetQuantity,
    );
    const painted = { ...paint, quantity: 0.0037 };
    expect(() => toSheet({ ...editor, productSteps: [step("Embalagem", null, [painted] as never)] })).not.toThrow();
    const precise = (quantity: string) => ({
      ...editor,
      lines: [line, { key: 2, item: { materialId: "m1", quantity, unitId: "u1" } }],
    });
    expect(() => toSheet(precise("0,00375"))).toThrow(sheetQuantity);
    expect(toSheet(precise("0,0037")).materials).toEqual([
      { materialId: "m1", quantity: new JsonDecimal("0.0037"), unitId: "u1" },
    ]);
  });

  /** ADR 0018: a ficha salva com a quantidade de material em quatro casas não precisa ser gravada de novo para publicar. */
  test("a quantidade de material com quatro casas não pede gravar o rascunho de novo", () => {
    const step = {
      name: "Pintura",
      parameters: [
        { kind: "material", quantity: 0.0037 },
        { kind: "time", minutes: 1.25 },
      ],
    };
    const sheet = { pieces: [{ quantity: 3, thicknessMm: 2.5, steps: [step] }], materials: [{ quantity: 0.0037 }] };
    expect(hasUntypedNumber(sheet)).toBe(false);
    expect(hasUntypedNumber({ inputs: [{ perPiece: 0.0037 }], materials: [{ perUnit: 0.0037 }] })).toBe(false);
    expect(hasUntypedNumber({ materials: [{ quantity: 0.00375 }] })).toBe(true);
    expect(hasUntypedNumber({ inputs: [{ perPiece: 0.00375 }] })).toBe(true);
    expect(hasUntypedNumber({ ...sheet, pieces: [{ ...sheet.pieces[0], thicknessMm: 2.125 }] })).toBe(true);
    expect(hasUntypedNumber({ steps: [{ parameters: [{ kind: "time", minutes: 0.0037 }] }] })).toBe(true);
  });

  test("a ficha só publica com o setor de cada etapa, das peças e do produto", () => {
    const sheet = (pieceSteps: ReturnType<typeof step>[], productSteps: ReturnType<typeof step>[]) => ({
      productSteps,
      lines: [
        { key: 1, item: { materialId: "m1", quantity: "1", unitId: "u1" } },
        { key: 2, item: { partId: "a", quantity: 1, steps: pieceSteps } },
      ],
    });
    expect(() => requireSectors(sheet([step("corte", "c")], [step("Embalagem", "e")]))).not.toThrow();
    expect(() => requireSectors(sheet([step("corte", "c"), step("Solda")], []))).toThrow(
      new Error("Escolha o setor da etapa Solda."),
    );
    expect(() => requireSectors(sheet([], [step("Embalagem", "e"), step("Limpeza", "")]))).toThrow(
      new Error("Escolha o setor da etapa Limpeza."),
    );
  });

  test("material repetido entre etapas soma no total previsto", () => {
    const material = (materialId: string, quantity: number) => ({
      kind: "material" as const,
      name: "Consumo",
      materialId,
      unitId: "u-" + materialId,
      quantity,
    });
    const totals = materialTotals({
      materials: [{ materialId: "tinta", unitId: "u-tinta", quantity: 1 }],
      pieces: [
        {
          partId: "a",
          quantity: 1,
          steps: [
            "corte",
            { name: "pintura", parameters: [material("tinta", 0.5), { kind: "time", name: "Secagem", minutes: 3 }] },
            { name: "Solda", parameters: [material("arame", 2), { ...material("gas", 1), quantity: null }] },
          ],
        },
        { partId: "b", quantity: 1, steps: [{ name: "pintura", parameters: [material("tinta", 0.25)] }] },
      ],
      productSteps: [{ name: "Embalagem", parameters: [material("caixa", 1), material("arame", 1)] }, "Limpeza"],
    });
    expect(totals).toStrictEqual([
      { materialId: "tinta", unitId: "u-tinta", quantity: 1.75 },
      { materialId: "arame", unitId: "u-arame", quantity: 3 },
      { materialId: "caixa", unitId: "u-caixa", quantity: 1 },
    ]);
    expect(materialTotals({ pieces: [], materials: [] })).toEqual([]);
  });

  test("a linha sem roteiro segue a ficha da peça; a antiga que perde as etapas também", () => {
    const old = { partId: "p", quantity: 2, steps: [step("corte")], piecesPerPlate: 4, minutesPerCut: 3 };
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
      steps: [
        step("Corte Laser"),
        step("Limpeza", null, [{ kind: "time", name: "Tempo da etapa", minutes: 1 }] as never),
      ],
      thicknessMm: 2.5,
      piecesPerPlate: 33,
      minutesPerCut: 60,
    });
    // A ficha antiga traz o texto e os minutos na linha; o minuto antigo do corte calculado fica de fora, como no servidor.
    const legacy = { ...old, stageMinutes: { corte: 9 } };
    expect(pieceRoute(view, legacy)).toStrictEqual({ ...legacy, steps: [step("corte")] });
    expect(pieceRoute({} as Snapshot, line)).toStrictEqual(line);
    expect(frozenPart({} as Snapshot, line)).toBeUndefined();
  });
});
