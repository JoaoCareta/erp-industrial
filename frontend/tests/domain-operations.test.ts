import { counted } from "../packages/shared/src/domain/plural";
import { describe, expect, test } from "vitest";
import {
  completion,
  lost,
  paymentText,
  serviceOf,
  serviceOptions,
  unitOf,
  unregisteredPieces,
  type Shipment,
} from "../packages/outsourcing/src/domain/lots";
import {
  limitingParts,
  missingText,
  separationChecks,
  separationState,
  shortages,
  type Part,
} from "../packages/planning/src/domain/assembly";
import {
  canMovePart,
  canReverse,
  currentPlace,
  describeMove,
  manualMoves,
  moveFlow,
  moveLabels,
  movesAt,
  moveTitle,
} from "../packages/stock/src/domain/partMovements";
import {
  countedStages,
  freeAt,
  partStageLabel,
  physicalAt,
  READY,
  stageOf,
  stageOptions,
  stockStageLabel,
} from "../packages/stock/src/domain/partStages";
import { DECIMAL, JsonDecimal, parseDecimal, parsePositiveDecimal } from "../packages/shared/src/domain/decimal";
import { recountPreview } from "../packages/production/src/components/KitRecount";
import { lacking, pendingText, receiptNote } from "../packages/production/src/domain/corrections";
import {
  canReverse as canReverseStock,
  movementTitles,
  originLabels as stockOriginLabels,
  parseStockIntent,
  purchaseLabel,
  STOCK_READ_ERROR,
  type Movement,
} from "../packages/stock/src/domain/movements";

describe("montagem", () => {
  const part = (name: string, perKit: number, free: number, kits: number): Part => ({
    partId: name,
    name,
    perKit,
    ready: free,
    reserved: 0,
    free,
    kits,
  });
  const capacity = { kits: 2, bundle: false, parts: [part("A", 2, 4, 2), part("B", 1, 5, 5), part("C", 3, 6, 2)] };

  test("componentes que limitam a capacidade", () => {
    expect(limitingParts(capacity)).toEqual(["A", "C"]);
    expect(limitingParts({ ...capacity, kits: 9 })).toEqual([]);
  });

  test("faltas para separar kits", () => {
    expect(shortages(capacity, 2)).toEqual([]);
    expect(shortages(capacity, 3)).toEqual([
      { part: capacity.parts[0], missing: 2 },
      { part: capacity.parts[2], missing: 3 },
    ]);
    expect(shortages(capacity, 6)).toEqual([
      { part: capacity.parts[0], missing: 8 },
      { part: capacity.parts[1], missing: 1 },
      { part: capacity.parts[2], missing: 12 },
    ]);
  });

  /** ADR 0055: as livres negativas são o que falta às OS; a separação usa o que há, como o servidor confere. */
  test("a OS que guarda peças separa as que há, mesmo com as livres negativas", () => {
    const short = { ...capacity, parts: [part("A", 1, -10, 0)] };
    expect(shortages(short, 20, { A: 30 })).toEqual([]);
    expect(shortages(short, 21, { A: 30 })).toEqual([{ part: short.parts[0], missing: 1 }]);
    expect(shortages(short, 1)).toEqual([{ part: short.parts[0], missing: 11 }]);
  });

  test("textos de falta e de separação", () => {
    expect(missingText(1)).toBe("Falta 1 peça");
    expect(missingText(2)).toBe("Faltam 2 peças");
    expect(missingText(0)).toBe("Faltam 0 peças");
    expect(separationState({ id: "s", quantity: 5, consumed: 2, cancelled: false, lost: 0 })).toBe(
      "3 aguardando conferência",
    );
    expect(separationState({ id: "s", quantity: 5, consumed: 2, cancelled: true, lost: 0 })).toBe("Saldo liberado");
    // R2-03: o kit perdido no roteiro do produto sai da separação, mas não como conferido.
    expect(separationChecks({ id: "s", quantity: 5, consumed: 2, cancelled: false, lost: 0 })).toBe("Conferidas 2");
    const lost = { id: "s", quantity: 5, consumed: 3, cancelled: false, lost: 1 };
    expect([separationChecks(lost), separationState(lost)]).toEqual([
      "Conferidas 2 · Perdidas no roteiro 1",
      "2 aguardando conferência",
    ]);
    // Terceiro dia, T2-04: os números grandes com separador de milhar, como o resto do sistema mostra.
    expect(missingText(4000000)).toBe("Faltam 4.000.000 peças");
    const big = { id: "s", quantity: 1000000, consumed: 2001, cancelled: false, lost: 1000 };
    expect([separationChecks(big), separationState(big)]).toEqual([
      "Conferidas 1.001 · Perdidas no roteiro 1.000",
      "997.999 aguardando conferência",
    ]);
  });
});

describe("movimentos de peças", () => {
  test("rótulos, operações manuais e fluxos", () => {
    expect(moveLabels).toEqual({
      opening: "Inventário inicial",
      reserve: "Reserva",
      release: "Liberar reserva",
      assembly: "Montagem",
      assembleReserved: "Montar peças reservadas",
      loss: "Perda confirmada",
      gain: "Ajuste para mais",
      adjust: "Ajuste do estoque",
      reversal: "Estorno",
      excess: "Excedente da OS",
      allocate: "Reserva automática para OS",
      giveBack: "Devolução da OS",
      leftover: "Sobra da OS",
    });
    expect(manualMoves).toEqual([
      { value: "opening", label: "Inventário inicial" },
      { value: "reserve", label: "Reserva" },
      { value: "release", label: "Liberar reserva" },
      { value: "assembly", label: "Montagem" },
      { value: "assembleReserved", label: "Montar peças reservadas" },
      { value: "loss", label: "Perda confirmada" },
    ]);
    expect(moveFlow).toEqual({
      opening: [null, "free"],
      reserve: ["free", "reserved"],
      release: ["reserved", "free"],
      assembly: ["free", null],
      assembleReserved: ["reserved", null],
      loss: ["free", null],
    });
  });

  test("o movimento de sistema diz qual OS recebeu ou mandou as peças", () => {
    expect(moveTitle({ kind: "allocate", orderNumber: 12 })).toBe("Reserva automática para OS-0012");
    expect(moveTitle({ kind: "excess", orderNumber: 7 })).toBe("Excedente da OS-0007");
    expect(moveTitle({ kind: "giveBack", orderNumber: 10345 })).toBe("Devolução da OS-10345");
    expect(moveTitle({ kind: "leftover", orderNumber: 1 })).toBe("Sobra da OS-0001");
    expect(moveTitle({ kind: "reversal", orderNumber: 3 })).toBe("Estorno · OS-0003");
    expect(moveTitle({ kind: "allocate" })).toBe("Reserva automática para OS");
    expect(moveTitle({ kind: "opening", orderNumber: null })).toBe("Inventário inicial");
    // Um tipo novo do servidor, que esta tela ainda não conhece, aparece como veio.
    expect(moveTitle({ kind: "transfer", orderNumber: 4 })).toBe("transfer · OS-0004");
  });

  test("o estorno diz qual movimento desfez (A2-28)", () => {
    expect(moveTitle({ kind: "reversal", originKind: "gain" })).toBe("Estorno de ajuste para mais");
    expect(moveTitle({ kind: "reversal", originKind: "excess", orderNumber: 19 })).toBe(
      "Estorno de excedente da OS-0019",
    );
    expect(moveTitle({ kind: "loss", originKind: "gain" })).toBe("Perda confirmada");
  });

  test("rótulo da peça mostra a etapa ou pronta", () => {
    expect(stockStageLabel(null)).toBe("pronta");
    expect(stockStageLabel(undefined)).toBe("pronta");
    expect(stockStageLabel("Corte")).toBe("Corte");
    expect(partStageLabel("Chalé", "Corte")).toBe("Chalé · Corte");
    expect(partStageLabel("Chalé", null)).toBe("Chalé · pronta");
    expect(stageOptions(["Corte", "Pintura"])).toEqual([
      { value: READY, label: "Pronta" },
      { value: "Corte", label: "Corte" },
      { value: "Pintura", label: "Pintura" },
    ]);
    // Nenhuma etapa tem nome em branco: o servidor apara os nomes.
    expect(READY.trim()).toBe("");
    expect([stageOf(READY), stageOf("Corte"), stageOf(undefined)]).toEqual([null, "Corte", null]);
    const part = { free: 7, physical: 9, stages: [{ stage: "Corte", free: 3, physical: -4 }] };
    expect([freeAt(part, null), freeAt(part, "Corte"), freeAt(part, "Pintura")]).toEqual([7, 3, 0]);
    expect([physicalAt(part, null), physicalAt(part, "Corte"), physicalAt(part, "Pintura")]).toEqual([9, -4, 0]);
    expect(countedStages({ ...part, stageNames: ["Pintura"] })).toEqual(["Pintura", "Corte"]);
  });

  test("fora de pronta só há inventário e perda", () => {
    expect(movesAt(null, true)).toEqual(manualMoves);
    expect(movesAt("Corte", true)).toEqual([
      { value: "opening", label: "Inventário inicial" },
      { value: "loss", label: "Perda confirmada" },
    ]);
  });

  test("contar o estoque é só do administrador: lançar o inventário inicial e estornar ele e o antigo ajuste para mais", () => {
    const values = (stage: string | null) => movesAt(stage, false).map((move) => move.value);
    expect(values(null)).toEqual(["reserve", "release", "assembly", "assembleReserved", "loss"]);
    expect(values("Corte")).toEqual(["loss"]);
    const reversible = (administrator: boolean) =>
      ["opening", "gain", "loss"].filter((kind) => canReverse({ kind, reversible: true }, administrator));
    expect([reversible(true), reversible(false)]).toEqual([["opening", "gain", "loss"], ["loss"]]);
  });

  // Revalidação R3C: o servidor decide se o lançamento ainda se estorna (sistema, estorno, já estornado ou já dado a uma OS).
  test("o estorno de peças aparece só quando o servidor diz que o lançamento ainda se estorna", () => {
    expect([true, false].map((reversible) => canReverse({ kind: "loss", reversible }, true))).toEqual([true, false]);
  });

  test("lança peças quem tem stock.write ou é administrador", () => {
    expect(canMovePart({ actions: ["stock.read", "stock.write"] })).toBe(true);
    expect(canMovePart({ actions: ["stock.read", "admin.open"] })).toBe(true);
    expect(canMovePart({ actions: ["stock.read"] })).toBe(false);
    expect(canMovePart({ actions: ["stock.unit", "stock.write.unit"], managed: true })).toBe(true);
    expect(canMovePart({ actions: ["stock.unit", "stock.write"], managed: true })).toBe(false);
    expect(canMovePart({ actions: ["stock.unit", "admin.open"], managed: true })).toBe(true);
  });

  test("lugar atual das peças", () => {
    expect(currentPlace("reserve", { free: 3 })).toBe("Livre (3)");
    expect(currentPlace("reserve", undefined)).toBe("Livre");
    expect(currentPlace("release", { free: 3 })).toBe("Reservado");
    expect(currentPlace("opening", { free: 3 })).toBe("Inventário inicial");
    expect(currentPlace("reversal", { free: 3 })).toBe("");
  });

  test("descrição da operação", () => {
    expect(describeMove("reserve", { free: 3 }, 3)).toBe("De: Livre (3) → Para: Reservado");
    expect(describeMove("reserve", { free: 3 }, 4)).toBe(
      "De: Livre (3) → Para: Reservado. Saldo livre insuficiente: 3 livres, 4 pedidas.",
    );
    expect(describeMove("reserve", undefined, 10)).toBe("De: Livre → Para: Reservado");
    expect(describeMove("release", { free: 3 }, 10)).toBe("De: Reservado → Para: Livre (3)");
    expect(describeMove("opening", { free: 0 }, 5)).toBe("De: Inventário inicial → Para: Livre (0)");
    expect(describeMove("assembly", { free: 1 }, 2)).toBe(
      "De: Livre (1) → Para: Consumo na montagem. Saldo livre insuficiente: 1 livre, 2 pedidas.",
    );
    expect(describeMove("assembleReserved", { free: 0 }, 2)).toBe("De: Reservado → Para: Consumo na montagem");
    expect(describeMove("loss", { free: 5 }, 2)).toBe("De: Livre (5) → Para: Baixa por perda");
    expect(describeMove("loss", { free: 0 }, 1)).toBe(
      "De: Livre (0) → Para: Baixa por perda. Saldo livre insuficiente: 0 livres, 1 pedida.",
    );
    // A perda de peça guardada confere o que a OS escolhida guarda, não as livres.
    const holder = { orderId: "os-12", number: 12, quantity: 1 };
    expect(describeMove("loss", { free: 0, holder }, 1)).toBe("De: OS-0012 (1) → Para: Baixa por perda");
    expect(describeMove("loss", { free: 9, holder }, 2)).toBe(
      "De: OS-0012 (1) → Para: Baixa por perda. A OS-0012 guarda 1 peça destas, 2 pedidas.",
    );
    expect(describeMove("", { free: 5 }, 2)).toBe(
      "Escolha a peça e a operação para ver de onde as peças saem e para onde vão.",
    );
  });
});

describe("remessas", () => {
  const lot = (patch: Partial<Shipment>): Shipment => ({
    ...{ id: "l", orderId: "o", pieceIndex: 0 },
    state: "open",
    number: 1,
    lotNumber: 1,
    piece: "Lateral",
    partner: "Oficina",
    date: "2026-12-01",
    quantity: 10,
    unitPrice: "2.50",
    contractUnit: "piece",
    delivered: 0,
    pending: 10,
    withPartner: 10,
    releaseOnCompletion: false,
    releasedOn: null,
    serviceOnReturned: null,
    deliveries: [],
    supplements: [],
    ...patch,
  });
  const delivery = (returned: number, lostCount: number) => ({
    id: "d",
    date: "",
    returned,
    lost: lostCount,
    note: "",
  });

  test("rótulos e serviços", () => {
    expect([unitOf("piece", 1), unitOf("piece", 0), unitOf("kit", 1), unitOf("kit", 2)]).toEqual([
      "peça",
      "peças",
      "produto",
      "produtos",
    ]);
    const pieces = [
      { name: "Lateral", registered: true, steps: ["Corte", "Pintura"] },
      { name: "Fundo", registered: false, steps: ["Corte"] },
      { name: "Tampo", registered: true, steps: ["Corte"] },
    ];
    const productSteps = ["Montagem", "Embalagem"];
    const orders = [{ id: "o1", number: 7, productName: "Kit", pieces, kits: true, productSteps }];
    // C4: a peça da OS sem vínculo com o cadastro sai das escolhas, sem mudar o índice das demais. R1-07: por peça, uma
    // escolha por etapa da peça, a que o terceiro faz.
    expect(serviceOptions(orders, (n) => "OS-" + n)).toEqual([
      { value: "o1|kit", label: "OS-7 · Kit · Todas as etapas do produto" },
      { value: "o1|kit|0", label: "OS-7 · Kit · Montagem por produto" },
      { value: "o1|kit|1", label: "OS-7 · Kit · Embalagem por produto" },
      { value: "o1|0|0", label: "OS-7 · Kit · Lateral · Corte por peça" },
      { value: "o1|0|1", label: "OS-7 · Kit · Lateral · Pintura por peça" },
      { value: "o1|2|0", label: "OS-7 · Kit · Tampo · Corte por peça" },
    ]);
    // A1-42: a OS de produto intermediário não produz kits e não oferece a montagem por kit.
    const plate = {
      id: "o2",
      number: 8,
      productName: "Placa pintada",
      pieces: [{ name: "Placa", registered: true, steps: ["Pintura"] }],
      kits: false,
      productSteps: [],
    };
    // Sem etapas do produto na ficha, a remessa por produto é uma só, como antes.
    expect(serviceOptions([{ ...plate, kits: true, pieces: [] }], (n) => "OS-" + n)).toEqual([
      { value: "o2|kit", label: "OS-8 · Placa pintada · Montagem do produto" },
    ]);
    expect(serviceOptions([plate], (n) => "OS-" + n)).toEqual([
      { value: "o2|0|0", label: "OS-8 · Placa pintada · Placa · Pintura por peça" },
    ]);
    expect(unregisteredPieces(orders, (n) => "OS-" + n)).toEqual(["OS-7 · Fundo"]);
    expect(serviceOf("o1|kit")).toStrictEqual({ orderId: "o1", contractUnit: "kit" });
    expect(serviceOf("o1|kit|1")).toStrictEqual({ orderId: "o1", contractUnit: "kit", stepIndex: 1 });
    expect(serviceOf("o1|2|1")).toStrictEqual({ orderId: "o1", pieceIndex: 2, stepIndex: 1 });
  });

  test("totais, perdas e conclusão", () => {
    const lots = [
      lot({ quantity: 10, delivered: 4, pending: 5, deliveries: [delivery(4, 1)] }),
      lot({ quantity: 3, delivered: 1, pending: 2, deliveries: [delivery(1, 0), delivery(0, 2)] }),
    ];
    expect(lost(lots[1])).toBe(2);
    expect(completion(lot({ quantity: 3, delivered: 1 }))).toBe("33,3");
    expect(completion(lot({ quantity: 10, delivered: 10 }))).toBe("100");
  });

  test("texto do pagamento", () => {
    expect(paymentText(lot({ releasedOn: "2026-12-01", quantity: 4, delivered: 4 }))).toBe(
      "R$ 10,00 liberados em 01/12/2026",
    );
    expect(
      paymentText(lot({ releasedOn: "2026-12-01", delivered: 10, unitPrice: null, releaseOnCompletion: true })),
    ).toBe("Serviço liberado em 01/12/2026");
    // Terceiro dia, Q1-11: encerrado com a perda, a liberação paga só as devolvidas.
    expect(paymentText(lot({ releasedOn: "2026-12-01", delivered: 4, releaseOnCompletion: true }))).toBe(
      "Encerrado com a perda: R$ 10,00 liberados em 01/12/2026",
    );
    expect(paymentText(lot({ releaseOnCompletion: true, serviceOnReturned: "1" }))).toBe(
      "A liberação aguarda a conclusão do lote.",
    );
    expect(paymentText(lot({}))).toBeNull();
    expect(paymentText(lot({ serviceOnReturned: "1234.5" }))).toBe("Serviço sobre peças devolvidas · R$\u00a01.234,50");
  });
});

describe("estoque", () => {
  test("títulos e mensagem de leitura", () => {
    expect(movementTitles).toEqual({
      opening: "Inventário inicial",
      receipt: "Entrada",
      reversal: "Estorno",
      consumption: "Consumo da produção",
      internal: "Produção interna",
      return: "Devolução de apontamento",
      adjustment: "Ajuste do estoque",
    });
    expect(STOCK_READ_ERROR).toBe("Não foi possível consultar o estoque.");
  });

  test("só inventário inicial e entradas são estornáveis, uma vez", () => {
    const movement = (requestId: string, kind: Movement["kind"]): Movement => ({
      ...{ requestId, kind, sourceId: null, orderId: null, reportId: null },
      quantity: "1",
      occurredAt: "",
    });
    const kinds = ["opening", "receipt", "reversal", "consumption", "internal"] as const;
    const reversible = (administrator: boolean) =>
      kinds.filter((kind) => canReverseStock(movement("r1", kind), administrator));
    expect([reversible(true), reversible(false)]).toEqual([["opening", "receipt"], ["receipt"]]);
    expect(canReverseStock({ ...movement("r2", "receipt"), reversed: true }, true)).toBe(false);
    // Dia na fábrica, A1-23: a entrada que veio de compra se estorna em Compras.
    const purchase = { id: "p1", supplier: "Ferragens Silva", date: "2026-12-09" };
    expect(canReverseStock({ ...movement("r3", "receipt"), purchase }, true)).toBe(false);
    expect(canReverseStock({ ...movement("r4", "receipt"), purchase: null }, true)).toBe(true);
    expect(purchaseLabel(purchase)).toBe("Compra · Ferragens Silva · 09/12/2026");
  });

  test("rótulo da origem de um estorno vem do servidor quando a origem está em outra página", () => {
    const at = (instant: string) => "às " + instant;
    const labels = stockOriginLabels(
      [
        {
          ...{ requestId: "e", orderId: null, reportId: null },
          kind: "reversal",
          sourceId: "o",
          sourceKind: "receipt",
          sourceAt: "t0",
          quantity: "-1",
          occurredAt: "t1",
        },
        {
          requestId: "r",
          kind: "receipt",
          sourceId: null,
          orderId: null,
          reportId: null,
          quantity: "1",
          occurredAt: "t2",
        },
        {
          ...{ requestId: "x", orderId: null, reportId: null },
          kind: "reversal",
          sourceId: "r",
          sourceKind: "receipt",
          sourceAt: "outro",
          quantity: "-1",
          occurredAt: "t3",
        },
      ],
      at,
    );
    expect(labels.get("o")).toBe("Entrada · às t0");
    expect(labels.get("e")).toBe("Estorno · às t1");
    expect(labels.get("r")).toBe("Entrada · às t2");
  });

  /** Dia na fábrica, R1-04: o estorno de uma compra aponta para a compra, nesta página ou em outra. */
  test("a origem do estorno de uma compra é a compra, com o fornecedor e a data da compra", () => {
    const purchase = { id: "p1", supplier: "Madeireira Paraná Ltda", date: "2026-12-11" };
    const sourcePurchase = { ...purchase, id: "p2", date: "2026-12-10" };
    const labels = stockOriginLabels(
      [
        {
          ...{ requestId: "e", orderId: null, reportId: null },
          kind: "reversal",
          sourceId: "r",
          sourceKind: "receipt",
          sourceAt: "t0",
          quantity: "-1",
          occurredAt: "t1",
        },
        {
          requestId: "r",
          kind: "receipt",
          sourceId: null,
          orderId: null,
          reportId: null,
          purchase,
          quantity: "1",
          occurredAt: "t0",
        },
        {
          ...{ requestId: "x", orderId: null, reportId: null },
          kind: "reversal",
          sourceId: "o",
          sourceKind: "receipt",
          sourceAt: "t2",
          sourcePurchase,
          quantity: "-1",
          occurredAt: "t3",
        },
      ],
      (instant) => "às " + instant,
    );
    expect(labels.get("r")).toBe("Compra · Madeireira Paraná Ltda · 11/12/2026");
    expect(labels.get("o")).toBe("Compra · Madeireira Paraná Ltda · 10/12/2026");
  });

  test("intenções de estoque guardadas", () => {
    const entry = { requestId: "r1", quantity: "1.5", unitId: "u1", sourceId: "s1", extra: 1 };
    expect(parseStockIntent({ ...entry, kind: "opening" })).toStrictEqual({
      kind: "opening",
      quantity: "1.5",
      requestId: "r1",
    });
    expect(parseStockIntent({ ...entry, kind: "receipt" })).toStrictEqual({
      kind: "receipt",
      quantity: "1.5",
      requestId: "r1",
    });
    expect(parseStockIntent({ ...entry, kind: "reversal" })).toStrictEqual({
      kind: "reversal",
      sourceId: "s1",
      requestId: "r1",
    });
    expect(parseStockIntent({ ...entry, kind: "consumption" })).toBeNull();
    expect(parseStockIntent({ ...entry, kind: "opening", quantity: "1,5" })).toBeNull();
    expect(parseStockIntent({ ...entry, kind: "reversal", sourceId: "" })).toBeNull();
    expect(parseStockIntent({ ...entry, kind: "reversal", requestId: "r 1" })).toBeNull();
    expect(parseStockIntent({ ...entry, kind: "opening", requestId: 1 })).toBeNull();
    expect(parseStockIntent("r1")).toBeNull();
  });
});

describe("decimal", () => {
  test("formato aceito pelo backend", () => {
    expect(DECIMAL.test("123456789012.12")).toBe(true);
    expect(DECIMAL.test("1.123")).toBe(false);
    expect(parseDecimal(" 1,5 ")).toBe("1.5");
    expect(parseDecimal("1.1234567")).toBeNull();
    expect(parsePositiveDecimal("0.000")).toBeNull();
    expect(parsePositiveDecimal("0.01")).toBe("0.01");
    expect(parsePositiveDecimal("0.001")).toBeNull();
    expect(parsePositiveDecimal("x")).toBeNull();
  });

  test("JsonDecimal guarda o texto válido e recusa o inválido", () => {
    expect(new JsonDecimal("0.1").text).toBe("0.1");
    expect(() => new JsonDecimal("1,5")).toThrow(new Error("Decimal inválido: 1,5"));
  });
});

describe("recontagem com o disponível negativo", () => {
  test("a correção para mais entra; só a redução fica por conciliar", () => {
    const line = { id: "rec", quantity: 10, effective: 10, revision: 0, lost: 0, actor: null, receivedAt: null };
    const preview = (counted: string) => recountPreview([line], -5, { receipt: "rec|0", counted });
    expect(preview("12")).toBe("Ajuste de 2 unidades. Saldo projetado: -3.");
    expect(preview("9")).toBe("Ajuste de -1 unidade. Faltam 6 unidades para conciliar.");
  });
});

describe("plural", () => {
  test("singular só para um", () => {
    expect(counted(1, "pessoa", "pessoas")).toBe("1 pessoa");
    expect(counted(0, "pessoa", "pessoas")).toBe("0 pessoas");
    expect(counted(2, "livre", "livres")).toBe("2 livres");
  });
});
/** A2-27 (dia na fábrica): a divergência aberta diz o que ficou retido e o que falta, com o verbo no número certo. */
describe("divergência aberta", () => {
  test("diz o que falta, na prévia, na linha da correção e na conferência que entra", () => {
    expect(lacking(1)).toBe("Falta 1 unidade");
    expect(lacking(3)).toBe("Faltam 3 unidades");
    // R2-08: retém o que o saldo cobre da redução; retido e falta somam a redução.
    expect(pendingText({ prior: 11, counted: 5, missing: 1 })).toBe(
      "A conferência segue com 11 unidades até conciliar, e a divergência retém 5 unidades do saldo do produto. " +
        "Falta 1 unidade no saldo para conciliar.",
    );
    expect(pendingText({ prior: 11, counted: 0, missing: 1 })).toBe(
      "A conferência segue com 11 unidades até conciliar, e a divergência retém 10 unidades do saldo do produto. " +
        "Falta 1 unidade no saldo para conciliar.",
    );
    expect(pendingText({ prior: 3, counted: 0, missing: 3 })).toBe(
      "A conferência segue com 3 unidades até conciliar, e o saldo do produto não tem unidade para a divergência reter. " +
        "Faltam 3 unidades no saldo para conciliar.",
    );
    expect(pendingText({ prior: 11, counted: 5, missing: 0 })).toContain("O saldo já cobre a divergência: concilie.");
    expect(receiptNote(null)).toBe("");
    expect(receiptNote(undefined)).toBe("");
    expect(receiptNote(0)).toBe(" A entrada cobre a divergência aberta desta OS: concilie em Corrigir conferência.");
    expect(receiptNote(2)).toBe(
      " A divergência aberta desta OS ainda retém as unidades do produto. Faltam 2 unidades para conciliar.",
    );
  });
});
