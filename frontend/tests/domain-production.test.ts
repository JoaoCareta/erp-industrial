import { describe, expect, test } from "vitest";
import {
  consumptionLabel,
  orderNumber,
  perKitOf,
  piecesInLot,
  plannedMaterial,
  plannedMinutes,
  prefilledConsumption,
  stepPercent,
  typedConsumption,
  type Execution,
  type MaterialUse,
  type StepProgress,
} from "../packages/production/src/domain/execution";
import {
  cardAmount,
  cardCount,
  excessNote,
  excessRoute,
  excessWarning,
  fromStockNote,
  lostAmount,
  partnerWork,
  pendingCounts,
  reversalText,
  splitReport,
  stockAccount,
} from "../packages/production/src/domain/excess";
import { parseCreate, parseReceipt, parseReport } from "../packages/production/src/domain/intents";
import {
  chosenLane,
  finishedLabel,
  journey,
  laneKey,
  lanesFor,
  stageLabel,
} from "../packages/production/src/domain/kanban";
import {
  clockLine,
  idleStep,
  ownStart,
  reportedNotice,
  runningCard,
  typedMinutes,
  workedColumn,
  workedLabel,
} from "../packages/production/src/domain/starts";
import {
  closureDefaults,
  closureLeftover,
  closureLosses,
  cutRounding,
  initialChoice,
  quantityDifference,
  lotUnit,
  publishedChoices,
  intermediateProductOrders,
  releaseHeading,
  releaseText,
  statusLabels,
  type ConsumptionSummary,
  type Order,
} from "../packages/production/src/domain/order";

describe("intenção de criar OS", () => {
  const valid = {
    id: "c-1",
    productName: "Kit",
    unit: "kg",
    extra: true,
    data: { productId: "p_1", version: 2, quantity: 3, ignored: 1 },
  };

  test("devolve só os campos aceitos", () => {
    expect(parseCreate(valid)).toStrictEqual({
      id: "c-1",
      productName: "Kit",
      unit: "kg",
      data: { productId: "p_1", version: 2, quantity: 3 },
    });
    expect(parseCreate({ ...valid, unit: "u".repeat(32), productName: "n".repeat(512) })).toMatchObject({
      unit: "u".repeat(32),
      productName: "n".repeat(512),
    });
    expect(parseCreate({ ...valid, unit: "u".repeat(33) })).toStrictEqual({
      id: "c-1",
      productName: "Kit",
      unit: undefined,
      data: { productId: "p_1", version: 2, quantity: 3 },
    });
    expect(parseCreate({ ...valid, data: { ...valid.data, version: 1, quantity: 1 } })?.data).toStrictEqual({
      productId: "p_1",
      version: 1,
      quantity: 1,
    });
  });

  test.each([
    ["nulo", null],
    ["lista", [valid]],
    ["id inválido", { ...valid, id: "a b" }],
    ["nome longo", { ...valid, productName: "n".repeat(513) }],
    ["nome ausente", { ...valid, productName: 1 }],
    ["dados ausentes", { ...valid, data: "x" }],
    ["produto inválido", { ...valid, data: { ...valid.data, productId: "p/1" } }],
    ["versão zero", { ...valid, data: { ...valid.data, version: 0 } }],
    ["quantidade zero", { ...valid, data: { ...valid.data, quantity: 0 } }],
  ])("rejeita %s", (_, raw) => {
    expect(parseCreate(raw)).toBeNull();
  });
});

describe("intenção de apontamento", () => {
  const data = { pieceIndex: 0, stepIndex: 1, quantity: 2, consumption: null, extra: 1 };
  const valid = { orderId: "o-1", requestId: "r-1", data };

  test("sem perda, a perda não é enviada", () => {
    expect(parseReport(valid)).toStrictEqual({
      orderId: "o-1",
      requestId: "r-1",
      data: { pieceIndex: 0, stepIndex: 1, quantity: 2, consumption: null },
    });
  });

  test("perda e consumo voltam como foram guardados", () => {
    const consumption = { materialId: "m-1", quantity: "1.5", other: true };
    expect(parseReport({ ...valid, data: { ...data, quantity: 0, lost: 1, consumption } })).toStrictEqual({
      orderId: "o-1",
      requestId: "r-1",
      data: { pieceIndex: 0, stepIndex: 1, quantity: 0, lost: 1, consumption: { materialId: "m-1", quantity: "1.5" } },
    });
    expect(parseReport({ ...valid, data: { ...data, quantity: 1, lost: 0 } })?.data).toStrictEqual({
      pieceIndex: 0,
      stepIndex: 1,
      quantity: 1,
      consumption: null,
    });
  });

  /** Início e fim da tarefa: o tempo informado vai no fim, como no envio, e o reenvio repete o corpo byte a byte. */
  test("o tempo informado volta como foi guardado, depois do destino do excedente", () => {
    const typed = parseReport({ ...valid, data: { ...data, excess: 2, excessTo: "stock", minutes: 90 } });
    expect(JSON.stringify(typed?.data)).toBe(
      '{"pieceIndex":0,"stepIndex":1,"quantity":2,"consumption":null,"excess":2,"excessTo":"stock","minutes":90}',
    );
    expect(parseReport({ ...valid, data: { ...data, minutes: 5999 } })?.data).toStrictEqual({
      pieceIndex: 0,
      stepIndex: 1,
      quantity: 2,
      consumption: null,
      minutes: 5999,
    });
  });

  test.each([
    ["nulo", null],
    ["tempo zero", { ...valid, data: { ...data, minutes: 0 } }],
    ["tempo acima de 99 h 59", { ...valid, data: { ...data, minutes: 6000 } }],
    ["tempo fracionário", { ...valid, data: { ...data, minutes: 1.5 } }],
    ["tempo em texto", { ...valid, data: { ...data, minutes: "90" } }],
    ["id da OS inválido", { ...valid, orderId: "" }],
    ["requisição inválida", { ...valid, requestId: "r 1" }],
    ["dados ausentes", { ...valid, data: [] }],
    ["peça negativa", { ...valid, data: { ...data, pieceIndex: -1 } }],
    ["etapa negativa", { ...valid, data: { ...data, stepIndex: -1 } }],
    ["nenhuma peça", { ...valid, data: { ...data, quantity: 0, lost: 0 } }],
    ["quantidade negativa", { ...valid, data: { ...data, quantity: -1, lost: 2 } }],
    ["perda negativa", { ...valid, data: { ...data, quantity: 2, lost: -1 } }],
    ["perda fracionária", { ...valid, data: { ...data, quantity: 2, lost: 0.5 } }],
    ["consumo ausente", { ...valid, data: { ...data, consumption: undefined } }],
    ["consumo sem material", { ...valid, data: { ...data, consumption: { materialId: "", quantity: "1" } } }],
    ["consumo inválido", { ...valid, data: { ...data, consumption: { materialId: "m", quantity: "1,5" } } }],
    ["consumo em texto", { ...valid, data: { ...data, consumption: "m" } }],
  ])("rejeita %s", (_, raw) => {
    expect(parseReport(raw)).toBeNull();
  });
});

test("intenção de conferência", () => {
  expect(parseReceipt({ id: "o-1", quantity: 1, extra: 2 })).toStrictEqual({ id: "o-1", quantity: 1 });
  expect(parseReceipt({ id: "o-1", quantity: 0 })).toBeNull();
  expect(parseReceipt({ id: "o 1", quantity: 1 })).toBeNull();
  expect(parseReceipt(null)).toBeNull();
});

describe("ordem de produção", () => {
  test("a nota do necessário diz de quantas em quantas sai; com ciclos diferentes, só que é por ciclo inteiro", () => {
    const uses = (...cycles: number[]) =>
      cycles.map((platesPerCut) => ({
        inputs: [{ materialId: "mdf", step: "Corte", piecesPerPlate: 9, platesPerCut }],
      }));
    const noteOf = (required: string, ...cycles: number[]) =>
      cutRounding({ quantity: 2, pieces: uses(...cycles) } as unknown as Order, {
        materialId: "mdf",
        name: "MDF",
        unitCode: "PL",
        perKit: "0.5",
        required,
      });
    const note = (...cycles: number[]) => noteOf("7", ...cycles);
    // 0,5 × 2 kits = 1: sem arredondar, e no insumo sem rendimento, não há nota.
    expect(noteOf("1", 2)).toBeUndefined();
    expect(note()).toBeUndefined();
    expect(note(2, 2)).toBe("Necessário arredondado: sai de 2 em 2 PL.");
    expect(note(2, 5)).toBe("Necessário arredondado para ciclos inteiros de cada peça.");
  });
  test("rótulos e unidade do lote", () => {
    expect(statusLabels).toEqual({ draft: "Rascunho", released: "Liberada", closed: "Encerrada" });
    expect(lotUnit({ output: { unitCode: "kg" }, partial: true })).toBe("kg");
    expect(lotUnit({ output: null, partial: true })).toBe("unidades");
    expect(lotUnit({})).toBe("unidades");
    expect(lotUnit({ quantity: 1 })).toBe("unidade");
    expect(lotUnit({ quantity: 1, partial: true })).toBe("unidade");
    expect(lotUnit({ quantity: 1, output: { unitCode: "kg" } })).toBe("kg");
  });

  test("produtos pela versão mais recente e revisões da mais nova para a mais antiga", () => {
    const published = [
      { productId: "a", code: "A", name: "A2", version: 2 },
      { productId: "a", code: "A", name: "A1", version: 1 },
      { productId: "b", code: "B", name: "B1", version: 1 },
      { productId: "a", code: "A", name: "A3", version: 3 },
    ];
    const before = [...published];
    const { products, revisions } = publishedChoices(published, "a");
    expect(products.map((p) => p.name)).toEqual(["A3", "B1"]);
    expect(revisions.map((p) => p.name)).toEqual(["A3", "A2", "A1"]);
    expect(published).toEqual(before);
    expect(publishedChoices(published, "b").revisions.map((p) => p.name)).toEqual(["B1"]);
  });

  const order = (patch: Partial<Order>): Order => ({
    id: "o",
    number: 1,
    productId: "p",
    version: 1,
    quantity: 1,
    productCode: "P",
    productName: "Produto",
    status: "draft",
    createdAt: "2026-01-01",
    releasedAt: null,
    materials: [],
    pieces: [],
    ...patch,
  });
  const material = { materialId: "m", name: "MDF", unitCode: "PL", perKit: "1", required: "1" };

  test("título da liberação", () => {
    expect(releaseHeading(order({ status: "closed" }), true)).toBe("OS encerrada");
    expect(releaseHeading(order({ status: "released", materials: [material] }), true)).toBe("Em andamento");
    expect(releaseHeading(order({ status: "released", materials: [material] }), false)).toBe("Reserva confirmada");
    expect(releaseHeading(order({ status: "released" }), false)).toBe("OS liberada");
    expect(releaseHeading(order({ materials: [material] }), false)).toBe("Aguardando liberação");
  });

  test("texto da liberação", () => {
    expect(releaseText(order({ partial: true, status: "closed", closureReason: "Fim" }))).toBe(
      "Roteiro do setor autorizado para esta ordem.",
    );
    expect(releaseText(order({ status: "closed", closureReason: "Fim" }))).toBe("Fim");
    expect(releaseText(order({ status: "released" }))).toBe("A liberação desta OS mantém os saldos de estoque.");
    expect(releaseText(order({ status: "released", materials: [material] }))).toBe(
      "Acompanhe os saldos de material e as etapas das peças desta OS.",
    );
    expect(releaseText(order({ materials: [material] }))).toBe(
      "A liberação reserva os materiais da ficha para este lote e mantém o saldo físico.",
    );
  });
});

describe("execução", () => {
  test("número da OS e peças no lote", () => {
    expect(orderNumber(7)).toBe("OS-0007");
    expect(orderNumber(12345)).toBe("OS-12345");
    expect(piecesInLot(3, 4)).toBe(12n);
    expect(piecesInLot("9007199254740993", 2)).toBe(18014398509481986n);
  });

  test("percentual truncado da etapa", () => {
    expect(stepPercent("50", "200")).toBe(25);
    expect(stepPercent("2", "3")).toBe(66);
    expect(stepPercent("3", "3")).toBe(100);
  });

  test("material consumido na unidade da reserva", () => {
    const use = (materialId: string, name: string, unitCode: string): MaterialUse => ({
      materialId,
      name,
      unitCode,
      initial: "0",
      consumed: "0",
      remaining: "0",
    });
    const materials = [use("m1", "Chapa MDF", "PL"), use("m2", "Cola", "kg")];
    expect(consumptionLabel(materials, { materialId: "m2", quantity: "1234.50" })).toBe("Cola · 1.234,5 kg");
    expect(consumptionLabel(materials, { materialId: "m1", quantity: "1" })).toBe("Chapa MDF · 1 PL");
    expect(consumptionLabel(materials, { materialId: "m3", quantity: "1" })).toBe("");
  });

  test("material previsto do cartão segue a quantidade do cartão", () => {
    const glue = { kind: "material" as const, name: "Cola", materialId: "m2", quantity: 0.3 };
    expect(plannedMaterial(glue, 60, 4)).toBe(4.5);
    expect(plannedMaterial(glue, 10, 1)).toBe(3);
    expect(plannedMaterial({ kind: "info", name: "Cor", text: "azul" }, 10, 1)).toBe(0);
    expect(plannedMinutes({ kind: "time", name: "Tempo", minutes: 2 }, 6, 3)).toBe(4);
    expect(plannedMinutes({ kind: "info", name: "Cor", text: "azul" }, 6, 3)).toBe(0);
    // O "a cada" conta peças; a OS traz os minutos por kit: 2 peças por kit a 57 min a cada 98 são 114 por kit.
    expect(plannedMinutes({ kind: "time", name: "Corte", minutes: 114, every: 98 }, 98, 2)).toBe(57);
    const piece = { pieceIndex: 0, name: "Roda", total: "12", steps: [] };
    expect(perKitOf(piece, 3)).toBe(4);
    expect(perKitOf({ ...piece, product: true }, 3)).toBe(1);
    expect(perKitOf(piece, 0)).toBe(1);
  });

  /** Economia: o servidor manda o previsto do disponível inteiro; a tela o reparte pelas concluídas mais as perdidas. */
  test("o consumo previsto acompanha concluídas mais perdidas", () => {
    const paint = { materialId: "tinta", name: "Tinta", unitCode: "L", quantity: "1" };
    const plate = { materialId: "placa", name: "Placa", unitCode: "PL", quantity: "0.333333" };
    const step = { stepIndex: 1, name: "Pintura", completed: "0", available: "20", planned: [paint, plate] };
    const line = ({ materialId, name, unitCode }: typeof paint, planned: string) => ({
      materialId,
      name,
      unitCode,
      planned,
    });
    expect(prefilledConsumption(step, 8)).toEqual([line(paint, "0.4"), line(plate, "0.13")]);
    expect(prefilledConsumption(step, 20)).toEqual([line(paint, "1"), line(plate, "0.33")]);
    expect(
      prefilledConsumption({ ...step, available: "1", planned: [{ ...paint, quantity: "0.025" }] }, 1)[0].planned,
    ).toBe("0.03");
    expect(prefilledConsumption({ ...step, planned: undefined }, 8)).toEqual([]);
    expect(prefilledConsumption(step, 0).map((l) => l.planned)).toEqual(["0", "0"]);
  });

  /** O operador pode zerar o previsto: o zero vai explícito, e o servidor não baixa nada daquele material. */
  test("material zerado vai no apontamento como zero", () => {
    expect(
      typedConsumption([
        { materialId: "tinta", real: "0" },
        { materialId: "cola", real: "1,5" },
      ]),
    ).toEqual([
      { materialId: "tinta", quantity: "0" },
      { materialId: "cola", quantity: "1.5" },
    ]);
    expect(typedConsumption([])).toEqual([]);
    expect(typedConsumption([{ materialId: "tinta", real: "1,125" }])).toBe("Informe no máximo 2 casas decimais.");
    for (const real of ["", "-1", "abc"])
      expect(typedConsumption([{ materialId: "tinta", real }])).toBe(
        "Informe o consumo real de cada material com até duas casas decimais.",
      );
  });
});

describe("kanban", () => {
  const step = (stepIndex: number, name: string, completed: string, available: string) => ({
    stepIndex,
    name,
    completed,
    available,
  });
  const execution: Execution = {
    orderId: "o1",
    number: 1,
    productName: "Kit",
    quantity: 2,
    version: 1,
    materials: [],
    reports: [],
    pieces: [
      { pieceIndex: 0, name: "A", total: "4", steps: [step(0, "corte", "4", "1"), step(1, "pintura", "2", "0")] },
      {
        pieceIndex: 1,
        name: "B",
        total: "4",
        includesLastStep: false,
        steps: [step(0, "corte", "3", "2")],
      },
      { pieceIndex: 2, name: "C", total: "4", includesLastStep: true, steps: [step(0, "montagem", "0", "4")] },
      { pieceIndex: 3, name: "D", total: "4", steps: [] },
    ],
  };
  const [a, b, c] = execution.pieces;

  test("raias por etapa e concluídos pela última etapa do roteiro inteiro", () => {
    expect(lanesFor([execution])).toEqual([
      {
        name: "corte",
        finished: false,
        cards: [
          { order: execution, piece: a, step: a.steps[0], finished: false },
          { order: execution, piece: b, step: b.steps[0], finished: false },
        ],
      },
      { name: "pintura", finished: false, cards: [] },
      { name: "montagem", finished: false, cards: [{ order: execution, piece: c, step: c.steps[0], finished: false }] },
      { name: "Concluído", finished: true, cards: [{ order: execution, piece: a, step: a.steps[1], finished: true }] },
    ]);
    expect(lanesFor([])).toEqual([{ name: finishedLabel, cards: [], finished: true }]);
  });

  /** Revisão final: a etapa que zerou com um início aberto fica no quadro, para quem iniciou cancelar; sem início, sai. */
  test("a etapa sem peças com início aberto continua com o cartão", () => {
    const started = { ...step(1, "pintura", "4", "0"), starts: [{ since: "2026-12-17T11:12:00Z", mine: false }] };
    const piece = { pieceIndex: 0, name: "A", total: "4", steps: [step(0, "corte", "4", "0"), started] };
    const order: Execution = { ...execution, pieces: [piece] };
    expect(lanesFor([order])[1].cards).toEqual([{ order, piece, step: started, finished: false }]);
    const ended = { ...piece, steps: [piece.steps[0], { ...started, starts: [] }] };
    expect(lanesFor([{ ...order, pieces: [ended] }])[1].cards).toEqual([]);
  });

  /** Validação da auditoria de UI: "pintura" e "Pintura" gravadas em fichas diferentes são uma raia só. */
  test("etapas que só diferem na maiúscula ficam na mesma raia, com o nome gravado em cada cartão", () => {
    const piece = (pieceIndex: number, names: string[], product?: boolean) => ({
      ...{ pieceIndex, name: "P" + pieceIndex, total: "4", product },
      steps: names.map((name, i) => step(i, name, "0", "4")),
    });
    const lower: Execution = { ...execution, orderId: "o1", pieces: [piece(0, ["corte", "pintura"])] };
    const upper: Execution = {
      ...{ ...execution, orderId: "o2" },
      pieces: [piece(0, ["Corte", "Pintura", "Montagem"]), piece(1, ["PINTURA"], true)],
    };
    const lanes = lanesFor([lower, upper]);
    expect(lanes.map((lane) => stageLabel(lane.name, lane.product))).toEqual([
      ...["Corte", "Pintura", "Montagem", "PINTURA (produto)", "Concluído"],
    ]);
    expect(lanes[1].cards.map((card) => card.order.orderId + " " + card.step.name)).toEqual([
      "o1 pintura",
      "o2 Pintura",
    ]);
    for (const stage of ["pintura", "Pintura", "PINTURA"]) expect(chosenLane(lanes, stage)).toBe("pintura");
    expect(chosenLane(lanes, "#product:pintura")).toBe("#product:PINTURA");
    expect([chosenLane(lanes, ""), chosenLane(lanes, "Lixa")]).toEqual(["", "Lixa"]);
  });

  test("chave da raia", () => {
    expect(laneKey({ name: "Concluído", cards: [], finished: true })).toBe("#finished");
    expect(laneKey({ name: "corte", cards: [], finished: false })).toBe("corte");
    expect(laneKey({ name: "#corte", cards: [], finished: false })).toBe("##corte");
    expect(laneKey({ name: "corte", cards: [], finished: false, product: true })).toBe("#product:corte");
    expect(stageLabel("corte", true)).toBe("Corte (produto)");
    expect(stageLabel("corte")).toBe("Corte");
  });

  test("raias do produto vêm depois das peças mesmo com o mesmo nome", () => {
    const kit = {
      pieceIndex: 1,
      name: "Kit",
      total: "2",
      product: true,
      steps: [step(0, "embalagem", "1", "1"), step(1, "inspeção", "1", "0"), step(2, "expedição", "1", "0")],
    };
    const piece = { pieceIndex: 0, name: "A", total: "4", steps: [step(0, "embalagem", "4", "0")] };
    const routed: Execution = { ...execution, pieces: [kit, piece] };
    expect(lanesFor([routed])).toEqual([
      { name: "embalagem", finished: false, cards: [] },
      {
        name: "embalagem",
        finished: false,
        product: true,
        cards: [{ order: routed, piece: kit, step: kit.steps[0], finished: false }],
      },
      { name: "inspeção", finished: false, product: true, cards: [] },
      { name: "expedição", finished: false, product: true, cards: [] },
      { name: "Concluído", finished: true, cards: [{ order: routed, piece: kit, step: kit.steps[2], finished: true }] },
    ]);
    expect(lanesFor([routed]).map((lane) => lane.product)).toEqual([undefined, true, true, true, undefined]);
    // O setor que não vê o roteiro do produto recebe o trecho vazio: as peças prontas não viram kits concluídos.
    const sector: Execution = { ...routed, pieces: [piece, { ...kit, steps: [], includesLastStep: false }] };
    expect(lanesFor([sector]).at(-1)?.cards).toEqual([]);
  });
  test("as peças apontadas vão para a próxima etapa da mesma peça ou, na última, para o Concluído", () => {
    const piece = (steps: Execution["pieces"][0]["steps"]) => ({ pieceIndex: 0, name: "A", total: "4", steps });
    const from = { orderId: execution.orderId, pieceIndex: 0, stepIndex: 0 };
    const id = execution.orderId;
    const path = (steps: Execution["pieces"][0]["steps"], stepIndex = 0) =>
      journey(lanesFor([{ ...execution, pieces: [piece(steps)] }]), { ...from, stepIndex });
    // O cartão apontado esvaziou e saiu do quadro: a viagem parte da raia dele, na grafia dela.
    expect(path([step(0, "Corte", "4", "0"), step(1, "Pintura", "0", "4")])).toEqual({
      card: `${id}/0/0/step`,
      to: `${id}/0/1/step`,
      lane: "Corte",
    });
    expect(path([step(0, "Corte", "4", "0"), step(1, "Pintura", "2", "2")], 1)?.to).toBe(`${id}/0/1/done`);
    expect(path([step(0, "Corte", "0", "4"), step(1, "Pintura", "0", "0")])).toBeUndefined();
  });

  /**
   * Varredura V14: com roteiros diferentes, a raia segue a ordem dos roteiros (cada etapa depois das que vêm antes dela em
   * algum roteiro), e não a da primeira OS lida; entre as etapas livres, vale a lida primeiro.
   */
  test("as raias seguem a ordem dos roteiros, e não a da primeira OS lida", () => {
    const laser = {
      pieceIndex: 0,
      name: "A",
      total: "4",
      steps: [step(0, "Corte Laser", "0", "0"), step(1, "pintura", "0", "0")],
    };
    const full = {
      pieceIndex: 0,
      name: "B",
      total: "4",
      steps: [step(0, "corte", "0", "0"), step(1, "pintura", "0", "0"), step(2, "montagem", "0", "0")],
    };
    const first: Execution = { ...execution, orderId: "o1", pieces: [laser] };
    const second: Execution = { ...execution, orderId: "o2", pieces: [full] };
    const names = (orders: Execution[]) => lanesFor(orders).map((lane) => lane.name);
    expect(names([first, second])).toEqual(["Corte Laser", "corte", "pintura", "montagem", "Concluído"]);
    // Roteiros que se contradizem seguem a ordem de leitura, sem perder etapa.
    const back = { ...full, steps: [step(0, "pintura", "0", "0"), step(1, "corte", "0", "0")] };
    expect(names([second, { ...execution, orderId: "o3", pieces: [back] }])).toEqual([
      "corte",
      "pintura",
      "montagem",
      "Concluído",
    ]);
  });
});

describe("OS de produto intermediário pela falta (composição, 6.3)", () => {
  const published = [
    { productId: "vila", code: "VN2", name: "Vila", version: 1 },
    { productId: "pintada", code: "PBP", name: "Placa branca pintada", version: 1, outputUnitCode: "PL" },
    { productId: "pintada", code: "PBP", name: "Placa branca pintada", version: 2, outputUnitCode: "PL" },
    { productId: "antiga", code: "ANT", name: "Intermediário antigo", version: 1, outputUnitCode: null },
  ];
  const line = (materialId: string, quantity: string) => ({ materialId, name: materialId, unitCode: "PL", quantity });

  test("só a falta de um produto intermediário com ficha vira OS, pela quantidade inteira para cima", () => {
    const items = [line("caixa", "50"), line("pintada", "3.000001"), line("antiga", "2"), line("vila", "1")];
    expect(intermediateProductOrders(items, published)).toEqual([{ ...line("pintada", "3.000001"), lot: 4 }]);
    expect(intermediateProductOrders([line("pintada", "4")], published).map((m) => m.lot)).toEqual([4]);
  });

  test("a Nova OS abre com a última versão e a quantidade; sem ficha, em branco", () => {
    const blank = { productId: "", version: "", quantity: "" };
    expect(initialChoice(published, { productId: "pintada", quantity: 4 })).toEqual({
      productId: "pintada",
      version: "2",
      quantity: "4",
    });
    expect(initialChoice(published, { productId: "sumiu", quantity: 4 })).toEqual(blank);
    expect(initialChoice(published)).toEqual(blank);
  });
});

describe("conferência do encerramento (Economia)", () => {
  const use = (materialId: string, consumed: string, remaining: string): MaterialUse => ({
    materialId,
    name: materialId === "mdf" ? "Placa de MDF" : "Caixa",
    unitCode: "PL",
    initial: "30",
    consumed,
    remaining,
  });
  const summary: ConsumptionSummary = {
    saving: null,
    excess: null,
    net: null,
    materials: [
      {
        materialId: "mdf",
        name: "Placa de MDF",
        unitCode: "PL",
        planned: "12",
        actual: "11.5",
        amount: null,
        uncosted: false,
        steps: [],
      },
    ],
  };

  test("a conferência começa sem perda e a sobra pelo reservado restante", () => {
    expect(closureDefaults(summary, [use("mdf", "11.5", "18.5"), use("box", "0", "100")])).toEqual([
      {
        materialId: "mdf",
        name: "Placa de MDF",
        unitCode: "PL",
        planned: "12",
        actual: "11.5",
        leftover: "18.5",
        loss: "",
      },
      { materialId: "box", name: "Caixa", unitCode: "PL", planned: null, actual: "0", leftover: "100", loss: "" },
    ]);
  });

  test("a sobra nunca fica negativa", () => {
    expect(closureDefaults(summary, [use("mdf", "31", "-1")])[0].leftover).toBe("0");
  });

  test("a sobra mostrada desconta a perda digitada, sem ficar negativa", () => {
    expect(closureLeftover("18.5", "")).toBe("18.5");
    expect(closureLeftover("18.5", "1,5")).toBe("17");
    expect(closureLeftover("18.5", "20")).toBe("0");
    expect(closureLeftover("18.5", "1.555")).toBe("18.5");
  });

  test("o encerramento envia só a perda maior que zero e recusa a terceira casa", () => {
    expect(
      closureLosses([
        { materialId: "mdf", loss: "1,5" },
        { materialId: "box", loss: "" },
        { materialId: "cola", loss: "0" },
      ]),
    ).toEqual([{ materialId: "mdf", quantity: "1.5" }]);
    expect(closureLosses([{ materialId: "mdf", loss: "1.555" }])).toBe("Informe no máximo 2 casas decimais.");
    expect(closureLosses([{ materialId: "mdf", loss: "-1" }])).toBe(
      "Informe a perda de cada material com até duas casas decimais.",
    );
  });

  test("a diferença é o real menos o previsto, sem ponto flutuante", () => {
    expect(quantityDifference("11.5", "12")).toBe("-0.5");
    expect(quantityDifference("0.3", "0.1")).toBe("0.2");
    expect(quantityDifference("12", "12")).toBe("0");
    expect(quantityDifference("1.000001", "0")).toBe("1.000001");
  });
});

describe("excedente e peças do estoque (estoque de peças)", () => {
  const step = (available: string, excess = "0", fromStock = "0") => ({
    stepIndex: 1,
    name: "Pintura",
    completed: "0",
    available,
    excess,
    fromStock,
  });

  test("aponta o lote antes do excedente", () => {
    const painting = step("100", "5");
    expect(splitReport(painting, null, 50, 1)).toEqual({ quantity: 50, lost: 1, excess: 0, excessLost: 0 });
    expect(splitReport(painting, null, 100, 0)).toEqual({ quantity: 100, lost: 0, excess: 0, excessLost: 0 });
    expect(splitReport(painting, null, 103, 2)).toEqual({ quantity: 100, lost: 0, excess: 3, excessLost: 2 });
    expect(splitReport(painting, null, 98, 4)).toEqual({ quantity: 98, lost: 2, excess: 0, excessLost: 2 });
    expect(splitReport(painting, null, 105, 0)).toEqual({ quantity: 100, lost: 0, excess: 5, excessLost: 0 });
    // Terceiro dia, T2-14: os avisos do Kanban terminam com ponto final.
    expect(splitReport(painting, null, 100, 6)).toBe("Excedente acima do disponível nesta etapa (5).");
    expect(splitReport(step("0", "5"), null, 2, 1)).toEqual({ quantity: 0, lost: 0, excess: 2, excessLost: 1 });
    const whole = "Informe peças concluídas ou perdidas como quantidade inteira, somando até ";
    expect(splitReport(step("100"), null, 101, 0)).toBe(whole + "100 (saldo da etapa).");
    expect(splitReport(step("100"), null, 99, 1)).toEqual({ quantity: 99, lost: 1, excess: 0, excessLost: 0 });
    expect(splitReport({ ...step("100"), excess: undefined }, null, 101, 0)).toMatch(/somando até 100 /);
    expect(splitReport(painting, null, 0, 0)).toBe(whole + "105 (saldo da etapa).");
    expect(splitReport(painting, null, 1.5, 0)).toBe(whole + "105 (saldo da etapa).");
    expect(splitReport(painting, null, 2, -1)).toBe(whole + "105 (saldo da etapa).");
    expect(splitReport(step("3000000000"), null, 1, 0)).toEqual({ quantity: 1, lost: 0, excess: 0, excessLost: 0 });
    expect(splitReport(step("3000000000"), null, 0, 0)).toBe(whole + "2147483647 (saldo da etapa).");
  });

  test("na primeira etapa o que passa do lote é excedente até o lote", () => {
    const cut = { ...step("100"), stepIndex: 0 };
    expect(splitReport(cut, 100, 105, 0)).toEqual({ quantity: 100, lost: 0, excess: 5, excessLost: 0 });
    // As peças boas completam o lote antes do excedente, também no corte: a perda que sobra é do excedente.
    expect(splitReport(cut, 100, 105, 3)).toEqual({ quantity: 100, lost: 0, excess: 5, excessLost: 3 });
    expect(splitReport(cut, 100, 98, 4)).toEqual({ quantity: 98, lost: 2, excess: 0, excessLost: 2 });
    expect(splitReport(cut, 100, 200, 0)).toEqual({ quantity: 100, lost: 0, excess: 100, excessLost: 0 });
    expect(splitReport(cut, 100, 199, 1)).toEqual({ quantity: 100, lost: 0, excess: 99, excessLost: 1 });
    // Dia na fábrica, A2-17: a recusa diz quantas a pessoa informou e quantas a etapa tem, antes do excedente.
    const over = (n: string) =>
      "Você informou " + n + " peças, mas só há 100 nesta etapa (e até mais 100 de excedente, o lote da peça).";
    expect(splitReport(cut, 100, 201, 0)).toBe(over("201"));
    expect(splitReport(cut, 100, 199, 2)).toBe(over("201"));
    expect(splitReport({ ...cut, available: "16" }, 16, 40, 0)).toBe(
      "Você informou 40 peças, mas só há 16 nesta etapa (e até mais 16 de excedente, o lote da peça).",
    );
    expect(splitReport({ ...cut, available: "1000" }, 1000, 2001, 0)).toMatch(
      /^Você informou 2\.001 peças, mas só há 1\.000 /,
    );
    expect(splitReport(cut, 100, 1, 199)).toEqual({ quantity: 1, lost: 99, excess: 0, excessLost: 100 });
    // Varredura V11: o teto da primeira etapa separa o saldo da etapa do excedente que o lote da peça permite.
    const ceiling = "somando até 100 (saldo da etapa), mais até 100 de excedente (o lote da peça).";
    expect(splitReport(cut, 100, 0, 0)).toBe(
      "Informe peças concluídas ou perdidas como quantidade inteira, " + ceiling,
    );
    expect(splitReport({ ...cut, available: "20" }, 20, -1, 0)).toMatch(
      /somando até 20 \(saldo da etapa\), mais até 20 /,
    );
  });

  /**
   * Terceiro dia, T2-06: as peças além do saldo da primeira etapa nascem excedente, e a tela diz antes de gravar o que fica no
   * lote e para onde vai o excedente.
   */
  test("o aviso do excedente que nasce diz o lote, o excedente e o destino", () => {
    const counts = { quantity: 20, lost: 0, excess: 20, excessLost: 0 };
    const last = { lot: 20, last: true, next: null, choice: null };
    expect(excessWarning(counts, last)).toBe("Você informou 40 peças: 20 do lote e 20 de excedente para o estoque.");
    const cut = { lot: 20, last: false, next: "Limpeza", choice: "next" as const };
    expect(excessWarning({ ...counts, lost: 1, quantity: 19, excess: 1000 }, cut)).toBe(
      "Você informou 1.020 peças: 20 do lote e 1.000 de excedente para Limpeza.",
    );
    expect(excessWarning(counts, { ...cut, next: null })).toMatch(/de excedente para a próxima etapa\.$/);
    expect(excessWarning(counts, { ...cut, choice: "stock" })).toMatch(/de excedente para o estoque\.$/);
    expect(excessWarning({ ...counts, excess: 2, excessLost: 1 }, last)).toBe(
      "Você informou 23 peças: 20 do lote, 2 de excedente para o estoque e 1 de excedente perdida.",
    );
    expect(excessWarning({ ...counts, excess: 0, excessLost: 2 }, last)).toBe(
      "Você informou 22 peças: 20 do lote e 2 de excedente perdidas.",
    );
    expect(excessWarning({ quantity: 0, lost: 0, excess: 1, excessLost: 0 }, last)).toBe(
      "Você informou 1 peça: 0 do lote e 1 de excedente para o estoque.",
    );
    // Sem excedente, sem contagem válida ou fora da primeira etapa (onde ele não nasce), nada.
    expect(excessWarning({ ...counts, excess: 0 }, last)).toBe("");
    expect(excessWarning(null, last)).toBe("");
    expect(excessWarning(counts, { ...last, lot: null })).toBe("");
  });

  /**
   * Terceiro dia, T2-07: o estorno devolve à etapa o lote do apontamento; o excedente volta à etapa aonde chegou, e na
   * primeira, onde nasceu, ele se desfaz: a janela não diz mais que 40 voltam quando a etapa volta a ter 20.
   */
  test("o aviso do estorno separa o lote do excedente", () => {
    const report = { pieceIndex: 0, stepIndex: 0, quantity: 20, consumption: [] };
    expect(reversalText(report)).toBe("O estorno devolve 20 peças à etapa e o consumo ao estoque.");
    expect(reversalText({ ...report, quantity: 0, lost: 1 })).toBe(
      "O estorno devolve 1 peça à etapa e o consumo ao estoque.",
    );
    expect(reversalText({ ...report, excess: 20 })).toBe(
      "O estorno devolve 20 peças à etapa, desfaz o excedente de 20 peças e devolve o consumo ao estoque.",
    );
    expect(reversalText({ ...report, quantity: 0, excess: 3, excessLost: 1 })).toBe(
      "O estorno desfaz o excedente de 4 peças e devolve o consumo ao estoque.",
    );
    expect(reversalText({ ...report, quantity: 0, excessLost: 1 })).toBe(
      "O estorno desfaz o excedente de 1 peça e devolve o consumo ao estoque.",
    );
    const later = { ...report, stepIndex: 1, quantity: 1000, lost: 2, excess: 5 };
    expect(reversalText(later)).toBe("O estorno devolve 1.002 peças e 5 de excedente à etapa e o consumo ao estoque.");
    expect(reversalText({ ...later, quantity: 0, lost: 0, excessLost: 1 })).toBe(
      "O estorno devolve 6 de excedente à etapa e o consumo ao estoque.",
    );
  });

  /**
   * Terceiro dia, Q2-04: o roteiro do produto conta kits, e o consumo ao estoque só entra no aviso quando o apontamento baixou
   * material (a visão do setor não traz o consumo).
   */
  test("o aviso do estorno do roteiro do produto diz kits e só cita o consumo que houve", () => {
    const report = { pieceIndex: 1, stepIndex: 0, quantity: 10, consumption: [] };
    expect(reversalText(report, true, false)).toBe("O estorno devolve 10 unidades à etapa.");
    expect(reversalText({ ...report, quantity: 0, lost: 1 }, true, false)).toBe("O estorno devolve 1 unidade à etapa.");
    expect(reversalText(report, true)).toBe("O estorno devolve 10 unidades à etapa e o consumo ao estoque.");
    const pieces = { ...report, quantity: 20 };
    expect(reversalText(pieces, false, false)).toBe("O estorno devolve 20 peças à etapa.");
    expect(reversalText({ ...pieces, excess: 20 }, false, false)).toBe(
      "O estorno devolve 20 peças à etapa e desfaz o excedente de 20 peças.",
    );
    expect(reversalText({ ...pieces, stepIndex: 1, excess: 5 }, false, false)).toBe(
      "O estorno devolve 20 peças e 5 de excedente à etapa.",
    );
    expect(reversalText({ ...pieces, quantity: 0, excess: 2 }, false, false)).toBe(
      "O estorno desfaz o excedente de 2 peças.",
    );
  });

  /** Terceiro dia, Q2-06: o que o terceiro fez na etapa é o concluído e o perdido menos os apontamentos vivos. */
  test("o que o terceiro fez na etapa é o concluído menos os apontamentos vivos", () => {
    const worked = { stepIndex: 1, name: "Limpeza", available: "0", completed: "19", lost: "1" };
    const live = {
      pieceIndex: 0,
      stepIndex: 1,
      quantity: 15,
      lost: 0,
      consumption: [],
      requestId: "a",
      occurredAt: "",
    };
    const undone = { ...live, requestId: "b", quantity: 9, reversed: true };
    expect(partnerWork(worked, [live, undone])).toBe("4 feitas no terceiro · 1 perdida no terceiro");
    expect(partnerWork({ ...worked, completed: "1", lost: "0" }, [])).toBe("1 feita no terceiro");
    expect(partnerWork({ ...worked, completed: "15", lost: undefined }, [live])).toBe("");
    expect(partnerWork({ ...worked, completed: "17", lost: "3" }, [{ ...live, lost: 2 }])).toBe(
      "2 feitas no terceiro · 1 perdida no terceiro",
    );
  });

  const card = (available: string, excess: string, finished = false) => {
    const painting = { ...step(available, excess), completed: "40" };
    const piece = { pieceIndex: 0, name: "A", total: "100", steps: [painting] };
    const order: Execution = { ...kit, pieces: [piece] };
    return { order, piece, step: painting, finished };
  };
  const kit: Execution = {
    orderId: "o1",
    number: 1,
    productName: "Kit",
    quantity: 100,
    version: 1,
    materials: [],
    reports: [],
    pieces: [],
  };

  test("a conta do estoque fecha com o número do cartão, do começo ao fim da etapa", () => {
    const account = (total: string, over: Partial<StepProgress>, finished = false) => {
      const base = card("30", "0", finished);
      const at = { ...base.step, completed: "0", ...over };
      return stockAccount({ ...base, piece: { ...base.piece, total }, step: at });
    };
    expect(account("150", { coveredByStock: "120" })).toBe("150 pedidas − 120 do estoque");
    expect(
      account("1500", { coveredByStock: "1200", available: "285", completed: "10", lost: "1", withPartner: "4" }),
    ).toBe("1.500 pedidas − 1.200 do estoque − 10 feitas − 1 perdida − 4 no terceiro");
    expect(account("150", { coveredByStock: "120", available: "29", completed: "1" })).toContain("− 1 feita");
    expect(account("150", { coveredByStock: "120", available: "10" })).toContain("− 20 não chegaram");
    expect(account("150", { coveredByStock: "120", available: "29" })).toContain("− 1 não chegou");
    expect(account("150", { coveredByStock: "0" })).toBe("");
    expect(account("150", {})).toBe("");
    expect(account("150", { coveredByStock: "120" }, true)).toBe("");
  });

  test("cartão mostra 100 + 5 excedente", () => {
    expect(cardAmount(card("1000", "5"))).toBe("1.000 + 5 excedente");
    expect(cardAmount(card("100", "0"))).toBe("100");
    expect(cardAmount(card("0", "5"))).toBe("0 + 5 excedente");
    expect(cardAmount(card("100", "5", true))).toBe("40");
    const old = card("100", "0");
    expect(cardAmount({ ...old, step: { ...old.step, excess: undefined } })).toBe("100");
    expect(cardCount(card("1", "0"))).toBe("1 para fazer");
    expect(cardCount(card("1", "5"))).toBe("1 + 5 excedente para fazer");
    expect(cardCount(card("100", "0"))).toBe("100 para fazer");
    const single = card("1", "0");
    expect(cardCount({ ...single, step: { ...single.step, excess: undefined } })).toBe("1 para fazer");
    expect(cardCount(card("100", "0", true))).toBe("40 concluídas");
    const one = card("100", "0", true);
    expect(cardCount({ ...one, step: { ...one.step, completed: "1" } })).toBe("1 concluída");
    const only = card("0", "5");
    const order = {
      ...kit,
      pieces: [{ ...only.piece, steps: [only.step, { ...only.step, stepIndex: 2, excess: "0" }] }],
    };
    expect(lanesFor([order])[0].cards).toHaveLength(1);
    expect(lanesFor([{ ...order, pieces: [card("0", "0").piece] }])[0].cards).toHaveLength(0);
  });

  /** Terceiro dia, T2-15: em Concluído, o cartão do roteiro do produto conta kits, e não "concluídas" como as peças. */
  test("o cartão do kit em Concluído diz kits concluídos", () => {
    const done = card("0", "0", true);
    const kit = { ...done, piece: { ...done.piece, product: true }, step: { ...done.step, completed: "19" } };
    expect(cardCount(kit)).toBe("19 unidades concluídas");
    expect(cardCount({ ...kit, step: { ...kit.step, completed: "1" } })).toBe("1 unidade concluída");
    expect(cardCount({ ...kit, step: { ...kit.step, completed: "1000" } })).toBe("1.000 unidades concluídas");
    expect(cardCount({ ...done, step: { ...done.step, completed: "19" } })).toBe("19 concluídas");
  });

  test("peças do estoque aparecem como do estoque", () => {
    expect(fromStockNote(step("100", "0", "5"))).toBe("5 do estoque");
    expect(fromStockNote(step("100", "0", "1000"))).toBe("1.000 do estoque");
    expect(fromStockNote(step("100"))).toBe("");
    expect(fromStockNote({ ...step("100"), fromStock: undefined })).toBe("");
  });

  test("o histórico mostra o excedente e o destino dele", () => {
    expect(excessNote({})).toBe("");
    expect(excessNote({ excess: 5, excessTo: "next" })).toBe(" + 5 excedente · segue");
    expect(excessNote({ excess: 5, excessTo: "stock" })).toBe(" + 5 excedente · estoque");
    expect(excessNote({ excess: 5 })).toBe(" + 5 excedente · estoque");
    expect(excessNote({ excessLost: 2 })).toBe("");
    expect(lostAmount({ excessLost: 2 })).toBe("2 excedente");
    expect(lostAmount({ lost: 1, excessLost: 2 })).toBe("1 + 2 excedente");
    expect(lostAmount({ lost: 3 })).toBe("3");
    expect(lostAmount({})).toBe("0");
    const pending = { pieceIndex: 0, stepIndex: 1, consumption: [] };
    expect(pendingCounts({ ...pending, quantity: 1000 })).toBe("1.000 peças");
    expect(pendingCounts({ ...pending, quantity: 0, lost: 4 })).toBe("0 peças · 4 perdidas");
    // Dia na fábrica, A2-22: sem perdida do lote, o "0 +" sobra; a perda é só do excedente.
    expect(pendingCounts({ ...pending, quantity: 100, excess: 5, excessTo: "next", excessLost: 1 })).toBe(
      "100 peças + 5 excedente · segue · 1 excedente perdida",
    );
    expect(pendingCounts({ ...pending, quantity: 20, excess: 2, excessTo: "next", excessLost: 2 })).toBe(
      "20 peças + 2 excedente · segue · 2 excedente perdidas",
    );
    expect(pendingCounts({ ...pending, quantity: 1, lost: 1 })).toBe("1 peça · 1 perdida");
    expect(pendingCounts({ ...pending, quantity: 1, lost: 1, excessLost: 1 })).toBe(
      "1 peça · 1 + 1 excedente perdidas",
    );
  });

  /** Dia na fábrica, A2-22: o apontamento do roteiro do produto conta kits, não peças. */
  test("o apontamento do roteiro do produto diz kits", () => {
    const pending = { pieceIndex: 1, stepIndex: 0, consumption: [] };
    expect(pendingCounts({ ...pending, quantity: 10 }, true)).toBe("10 unidades");
    expect(pendingCounts({ ...pending, quantity: 1 }, true)).toBe("1 unidade");
    expect(pendingCounts({ ...pending, quantity: 9, lost: 1 }, true)).toBe("9 unidades · 1 perdida");
    expect(pendingCounts({ ...pending, quantity: 8, lost: 2 }, true)).toBe("8 unidades · 2 perdidas");
    const product = { stepIndex: 0, name: "Montagem", available: "10", completed: "0", kits: true };
    expect(splitReport(product, null, 0, 0)).toBe(
      "Informe unidades concluídas ou perdidas como quantidade inteira, somando até 10 (saldo da etapa).",
    );
  });

  test("o excedente segue, vai para o estoque ou entra pronto", () => {
    const piece = {
      pieceIndex: 0,
      name: "A",
      total: "100",
      steps: [step("1"), { ...step("1"), stepIndex: 2, name: "Montagem" }],
    };
    expect(excessRoute(piece, piece.steps[0])).toEqual({ last: false, next: "Montagem" });
    expect(excessRoute(piece, piece.steps[1])).toEqual({ last: true, next: null });
    const partial = { ...piece, includesLastStep: false, steps: [piece.steps[1]] };
    expect(excessRoute(partial, piece.steps[1])).toEqual({ last: false, next: null });
    expect(excessRoute({ ...piece, steps: [piece.steps[0]] }, piece.steps[0])).toEqual({ last: true, next: null });
    expect(excessRoute({ ...piece, steps: [] }, piece.steps[0])).toEqual({ last: false, next: null });
  });
});

describe("início e fim da tarefa", () => {
  const zone = "America/Sao_Paulo";
  /** 09:37 na fábrica; o início às 08:12 do mesmo dia e às 16:10 da véspera. */
  const now = new Date("2026-12-17T12:37:00Z");
  const since = "2026-12-17T11:12:00Z";
  const yesterday = "2026-12-16T19:10:00Z";

  test("o tempo correndo diz desde quando e quanto já passou; o início de outro dia mostra só a data e a hora", () => {
    expect(clockLine(since, now, zone)).toBe("Desde 08:12 · 1 h 25 até agora");
    // O relógio cru da véspera (17 h 27) contradiria o tempo medido, que conta só o horário da equipe.
    expect(clockLine(yesterday, now, zone)).toBe("Desde 16/12, 16:10");
    expect(clockLine("2026-12-17T12:36:00Z", now, zone)).toBe("Desde 09:36 · 1 min até agora");
    // Antes de um minuto (ou com o relógio da máquina atrás do servidor), só a hora do início.
    expect(clockLine("2026-12-17T12:36:01Z", now, zone)).toBe("Desde 09:36");
    expect(clockLine("2026-12-17T12:40:00Z", now, zone)).toBe("Desde 09:40");
    // O dia é o da fábrica, não o de UTC: a meia-noite na fábrica já é outro dia, e a de UTC não.
    expect(clockLine("2026-12-17T02:50:00Z", new Date("2026-12-17T03:10:00Z"), zone)).toBe("Desde 16/12, 23:50");
    expect(clockLine("2026-12-16T23:50:00Z", new Date("2026-12-17T01:00:00Z"), zone)).toBe(
      "Desde 20:50 · 1 h 10 até agora",
    );
  });

  test("o cartão diz desde o início mais antigo e, para quem vê as pessoas, quem iniciou", () => {
    const starts = [
      { since, mine: false, person: "Carla" },
      { since: "2026-12-17T11:40:00Z", mine: true, id: "s-1", person: "Elisa" },
      { since: "2026-12-17T11:50:00Z", mine: false, person: "Davi" },
    ];
    expect(runningCard({ starts }, now, zone)).toEqual({
      since: "Em andamento desde 08:12",
      people: "Carla, Elisa e Davi",
    });
    expect(runningCard({ starts: [{ since: yesterday, mine: false }] }, now, zone)).toEqual({
      since: "Em andamento desde 16/12, 16:10",
      people: "",
    });
    expect(runningCard({ starts: [] }, now, zone)).toBeNull();
    expect(runningCard({}, now, zone)).toBeNull();
  });

  test("só o início da própria conta, com a chave, é o que o apontamento fecha e o Cancelar início apaga", () => {
    const own = { since, mine: true, id: "s-1" };
    expect(ownStart({ starts: [{ since, mine: false, person: "Carla" }, own] })).toEqual(own);
    expect(ownStart({ starts: [{ since, mine: false }] })).toBeUndefined();
    expect(ownStart({ starts: [{ since, mine: true }] })).toBeUndefined();
    expect(ownStart({})).toBeUndefined();
  });

  test("a etapa sem peças do lote nem excedente não tem o que apontar nem iniciar", () => {
    expect(idleStep({ available: "0" })).toBe(true);
    expect(idleStep({ available: "0", excess: "0" })).toBe(true);
    expect(idleStep({ available: "0", excess: "3" })).toBe(false);
    expect(idleStep({ available: "5" })).toBe(false);
  });

  const range = "Informe um tempo de 1 min a 99 h 59";
  test.each([
    ["", "", "Informe quanto tempo levou"],
    [" ", "", "Informe quanto tempo levou"],
    ["", " ", "Informe quanto tempo levou"],
    ["1", "30", 90],
    ["1", "1", 61],
    ["", "45", 45],
    ["2", "", 120],
    ["0", "1", 1],
    ["99", "59", 5999],
    ["0", "0", range],
    ["0", "", range],
    ["100", "0", range],
    ["", "90", 90],
    ["1,5", "", 90],
    ["1,5", "15", 105],
    ["0,01", "", 1],
    ["99", "60", range],
    ["", "6000", range],
    ["", "0", range],
    ["1", "1,5", range],
    ["-1", "90", range],
    ["-1", "30", range],
    ["", "-5", range],
    ["x", "", range],
  ])("%s h e %s min dão %s", (hours, minutes, expected) => {
    expect(typedMinutes(hours, minutes)).toBe(expected);
  });

  test("o histórico diz o tempo medido com o intervalo, o informado e a correção do administrador", () => {
    const at = { occurredAt: "2026-12-17T12:37:00Z" };
    expect(workedLabel({ ...at, startedAt: since, workedMinutes: 85 }, zone)).toBe(
      "Tempo medido: 1 h 25 · das 08:12 às 09:37",
    );
    expect(workedLabel({ ...at, workedMinutes: 90, workedTyped: true }, zone)).toBe("Tempo informado: 1 h 30");
    expect(workedLabel({ ...at, startedAt: since, workedMinutes: 120, workedFixed: true }, zone)).toBe(
      "Tempo medido: 2 h · das 08:12 às 09:37 · corrigido pelo administrador",
    );
    expect(workedLabel({ ...at, workedMinutes: 45, workedTyped: true, workedFixed: true }, zone)).toBe(
      "Tempo informado: 45 min · corrigido pelo administrador",
    );
    expect(workedLabel({ ...at, startedAt: yesterday, workedMinutes: 185 }, zone)).toBe(
      "Tempo medido: 3 h 05 · das 16/12, 16:10 às 09:37",
    );
    expect(workedLabel({ ...at, workedMinutes: 0 }, zone)).toBe("Tempo medido: 0 min");
    expect(workedLabel(at, zone)).toBe("");
  });

  test("a coluna Tempo do histórico: o tempo e a origem dele, ou o traço", () => {
    expect(workedColumn({})).toBe("—");
    expect(workedColumn({ workedMinutes: 85 })).toBe("1 h 25");
    expect(workedColumn({ workedMinutes: 90, workedTyped: true })).toBe("1 h 30 · informado");
    expect(workedColumn({ workedMinutes: 0, workedFixed: true })).toBe("0 min · corrigido");
    expect(workedColumn({ workedMinutes: 45, workedTyped: true, workedFixed: true })).toBe(
      "45 min · informado · corrigido",
    );
  });

  test("o apontamento confirmado diz o tempo medido; o informado e o sem tempo só o registro", () => {
    const at = { occurredAt: "2026-12-17T12:37:00Z" };
    const work = {
      reports: [
        { ...at, requestId: "medido", startedAt: since, workedMinutes: 85 },
        { ...at, requestId: "informado", workedMinutes: 30, workedTyped: true },
        { ...at, requestId: "antigo" },
        { ...at, requestId: "sem-minutos", startedAt: since },
      ],
    };
    expect(reportedNotice(work, "medido")).toBe("Apontamento registrado. Tempo medido: 1 h 25.");
    expect(
      reportedNotice({ reports: [{ ...at, requestId: "zero", startedAt: since, workedMinutes: 0 }] }, "zero"),
    ).toBe("Apontamento registrado. Tempo medido: 0 min.");
    expect(reportedNotice(work, "informado")).toBe("Apontamento registrado.");
    expect(reportedNotice(work, "antigo")).toBe("Apontamento registrado.");
    expect(reportedNotice(work, "sem-minutos")).toBe("Apontamento registrado.");
    expect(reportedNotice(work, "outro")).toBe("Apontamento registrado.");
  });
});
