import { describe, expect, test } from "vitest";
import {
  actualRate,
  asUnits,
  channelNameKey,
  costInputsRefusals,
  isPartial,
  isPercent,
  negotiate,
  offerInput,
  offerPrice,
  rateKeys,
  rateLabels,
  settingChanges,
  settingValue,
  switchMode,
  targetTerms,
  type Channel,
} from "../packages/costs/src/domain/pricing";
import {
  UNIT_PRICE_CENTS,
  bpsDecimal,
  centsDecimal,
  currency,
  discountCents,
  discountOf,
  discounted,
  netOf,
  percent,
  percentageOf,
  portion,
  lineCents,
  plusLines,
  priceOf,
  totalCents,
} from "../packages/shared/src/format/money";
import { shareOf } from "../packages/shared/src/format/quantity";

const channel: Channel = {
  id: "shopee",
  name: "Shopee",
  active: true,
  rates: { commission: 2000, fixed: 400, payment: 500, tax: 1100 },
  ref: 2800,
  fixedOverride: null,
};
const withRates = (rates: Partial<Channel["rates"]>, extra: Partial<Channel> = {}): Channel => ({
  ...channel,
  ...extra,
  rates: { ...channel.rates, ...rates },
});
const reader = (values: Record<string, string>) => (key: string) => values[key] ?? "";

describe("formatação e unidades", () => {
  test("rótulos e chaves das taxas", () => {
    expect(rateLabels).toEqual({
      commission: "Comissão",
      fixed: "Taxa fixa",
      payment: "Meio de pagamento",
      tax: "Imposto",
    });
    expect(rateKeys).toEqual(["commission", "fixed", "payment", "tax"]);
  });

  test("valores em reais e percentuais", () => {
    expect(centsDecimal(123456)).toBe("1234.56");
    expect(centsDecimal(5)).toBe("0.05");
    expect(centsDecimal(-5)).toBe("-0.05");
    expect(currency(123456)).toBe("R$\u00a01.234,56");
    expect(currency(-5n)).toBe("-R$\u00a00,05");
    expect(percent(1550)).toBe("15,50%");
  });

  /**
   * Dia na fábrica, R2-04: a tela soma a perda ao custo do encerramento como o servidor grava, cada linha aos centavos, e lê
   * o custo médio com as 12 casas gravadas (com 6, 0,03 × 0,1666667 dava 0 centavo em vez de 1).
   */
  test("o custo do encerramento com a perda é o que o servidor grava", () => {
    expect(plusLines("672.48", [{ quantity: "0.01", unitCost: "118.49" }])).toBe("673.66");
    expect(lineCents("0.03", "0.1666667")).toBe(1n);
    expect(lineCents("0.03", "0.166666")).toBe(0n);
    // Da 13ª casa em diante o custo é cortado, como no servidor.
    expect(lineCents("1", "0.0049999999999999")).toBe(0n);
  });

  test("bpsDecimal soma pontos-base no percentual decimal da API, o mesmo texto do centsDecimal da soma", () => {
    expect(bpsDecimal(2000, 500)).toBe("25.00");
    expect(bpsDecimal(1550)).toBe("15.50");
    expect(bpsDecimal(1, 0)).toBe("0.01");
    expect(bpsDecimal(0)).toBe("0.00");
    for (const [first, second] of [
      [2000, 500],
      [1, 9999],
      [3333, 3334],
    ] as const)
      expect(bpsDecimal(first, second)).toBe(centsDecimal(first + second));
  });

  test("percentuais são comissão, pagamento e imposto", () => {
    expect(["commission", "payment", "tax", "fixed", "ref", "fixedOverride"].map((k) => isPercent(k as never))).toEqual(
      [true, true, true, false, false, false],
    );
  });

  test("asUnits aceita duas casas até o teto do preço unitário do back (R$ 1 bilhão)", () => {
    expect(asUnits("12.5")).toBe(1250);
    expect(asUnits("0")).toBe(0);
    expect(asUnits("100", 10000)).toBe(10000);
    expect(asUnits("100.01", 10000)).toBeNull();
    expect(asUnits("99.99", 10000)).toBe(9999);
    expect(asUnits("1.234")).toBeNull();
    expect(asUnits("")).toBeNull();
    expect(asUnits("-1")).toBeNull();
    expect(asUnits("12,50")).toBeNull();
    expect(asUnits("999999999.99")).toBe(99999999999);
    expect(asUnits("1000000000")).toBe(UNIT_PRICE_CENTS);
    expect(asUnits("1000000000.01")).toBeNull();
    expect(asUnits("1234567890123")).toBeNull();
  });
});

describe("arredondamento", () => {
  test("portion arredonda ao centavo mais próximo, meio centavo para cima", () => {
    expect(portion(2000, 2000)).toBe(400n);
    expect(portion(2, 2500)).toBe(1n);
    expect(portion(1, 4999)).toBe(0n);
    expect(portion(1, 5000)).toBe(1n);
    expect(portion(5n, 5000)).toBe(3n);
  });

  test("as contas de dinheiro das telas moram no @erp/shared", () => {
    expect(totalCents(["10.50", "-2.25", "0.1"])).toBe(835n);
    expect(totalCents([])).toBe(0n);
    // O que vem depois dos centavos é cortado, sem arredondar.
    expect(totalCents(["0.129"])).toBe(12n);
    expect(priceOf("2.50", 4)).toBe(1000n);
    expect(netOf(1000n, [200n, 50n])).toBe(750n);
    expect(netOf(1000, [])).toBe(1000n);
    expect(discountCents(2800, 2660)).toBe(140);
    expect(discountOf(2800, 2660)).toBe(500n);
    expect(discountOf(2800, 2900)).toBe(-357n);
    expect(discounted(2800, 500)).toBe(2660n);
    expect(discounted(2801, 0)).toBe(2801n);
    expect(shareOf(1, 3)).toBe("33,3");
    expect(shareOf(10, 10)).toBe("100");
    expect(shareOf(1, 8)).toBe("12,5");
  });

  test("percentageOf com resultados positivos, nulos e negativos", () => {
    expect(percentageOf(380n, 2000)).toBe(1900n);
    expect(percentageOf(1n, 3)).toBe(3333n);
    expect(percentageOf(2n, 3)).toBe(6667n);
    expect(percentageOf(0n, 2800)).toBe(0n);
    expect(percentageOf(-150n, 1000)).toBe(-1500n);
    expect(percentageOf(-2n, 3)).toBe(-6667n);
    expect(percentageOf(150, 1000)).toBe(1500n);
  });
});

describe("taxas do canal", () => {
  test("a taxa fixa do produto substitui a do canal", () => {
    expect(actualRate(channel, "fixed")).toBe(400);
    expect(actualRate({ ...channel, fixedOverride: 250 }, "fixed")).toBe(250);
    expect(actualRate({ ...channel, fixedOverride: 0 }, "fixed")).toBe(0);
    expect(actualRate({ ...channel, fixedOverride: 250 }, "commission")).toBe(2000);
  });

  test("settingValue lê referência, taxa fixa do produto e taxas", () => {
    const configured = { ...channel, fixedOverride: 250 };
    expect(settingValue(configured, "ref")).toBe(2800);
    expect(settingValue(configured, "fixedOverride")).toBe(250);
    expect(settingValue(configured, "fixed")).toBe(400);
    expect(settingValue(configured, "commission")).toBe(2000);
  });
});

describe("settingChanges", () => {
  const keys = ["commission", "fixed", "ref", "fixedOverride"] as const;

  test("valores iguais não geram mudança", () => {
    expect(settingChanges(channel, keys, reader({ commission: "20", fixed: "4.00", ref: "28.00" }))).toEqual({
      fields: {},
      refusals: {},
    });
  });

  test("só os campos alterados, inclusive taxa fixa zero e texto vazio", () => {
    const read = reader({ commission: "25.5", fixed: "200.00", ref: "28", fixedOverride: "0" });
    expect(settingChanges(channel, keys, read)).toStrictEqual({
      fields: { commission: 2550, fixed: 20000, fixedOverride: 0 },
      refusals: {},
    });
    expect(settingChanges(channel, ["commission"], reader({}))).toStrictEqual({
      fields: { commission: null },
      refusals: {},
    });
  });

  test("percentual acima de 100% ou valor acima do teto é recusado, com o motivo de cada campo", () => {
    expect(settingChanges(channel, ["tax"], reader({ tax: "100" }))).toStrictEqual({
      fields: { tax: 10000 },
      refusals: {},
    });
    expect(settingChanges(channel, ["commission", "tax"], reader({ commission: "20", tax: "100.01" }))).toStrictEqual({
      fields: {},
      refusals: { tax: "Informe um percentual de até 100%." },
    });
    // Todas as recusas de uma vez: a pessoa corrige os dois campos antes de salvar de novo.
    const both = settingChanges(channel, ["commission", "tax"], reader({ commission: "101", tax: "-1" }));
    expect(Object.keys(both.refusals)).toEqual(["commission", "tax"]);
    expect(settingChanges(channel, ["fixed"], reader({ fixed: "abc" }))).toStrictEqual({
      fields: {},
      refusals: { fixed: "Informe um valor de até R$\u00a01.000.000.000,00." },
    });
  });

  /** Terceiro dia, Q1-05: o campo do canal mantém o "-" digitado, e a recusa diz que o negativo não vale. */
  test("o valor negativo é recusado com a frase de percentual ou de valor, antes de qualquer outra conferência", () => {
    expect(settingChanges(channel, ["commission"], reader({ commission: "-5" }))).toStrictEqual({
      fields: {},
      refusals: { commission: "Informe um percentual sem o sinal de menos." },
    });
    expect(settingChanges(channel, ["tax"], reader({ tax: "-0.5" }))).toStrictEqual({
      fields: {},
      refusals: { tax: "Informe um percentual sem o sinal de menos." },
    });
    expect(settingChanges(channel, ["fixed"], reader({ fixed: "-1" }))).toStrictEqual({
      fields: {},
      refusals: { fixed: "Informe um valor sem o sinal de menos." },
    });
    expect(settingChanges(channel, ["ref"], reader({ ref: "-" }))).toStrictEqual({
      fields: {},
      refusals: { ref: "Informe um valor sem o sinal de menos." },
    });
  });

  test("referência zero é inválida", () => {
    expect(settingChanges(channel, ["ref"], reader({ ref: "0" }))).toStrictEqual({
      fields: {},
      refusals: { ref: "Informe um preço de referência maior que zero." },
    });
    expect(settingChanges(channel, ["ref"], reader({ ref: "0.01" }))).toStrictEqual({
      fields: { ref: 1 },
      refusals: {},
    });
  });
});

describe("oferta", () => {
  test("offerInput usa o texto digitado ou a referência no modo preço", () => {
    expect(offerInput({ mode: "price", input: "12.00" }, 2800)).toBe("12.00");
    expect(offerInput({ mode: "price" }, 2800)).toBe("28.00");
    expect(offerInput({ mode: "price" }, null)).toBe("");
    expect(offerInput({ mode: "discount" }, 2800)).toBe("");
    expect(offerInput({ mode: "margin" }, 2800)).toBe("");
  });

  test("offerPrice por modo", () => {
    expect(offerPrice({ mode: "price" }, 2800, 1234, 9999)).toBe(1234);
    expect(offerPrice({ mode: "margin" }, 2800, 1234, 9999)).toBe(9999);
    expect(offerPrice({ mode: "discount" }, 2800, 1500, null)).toBe(2380);
    expect(offerPrice({ mode: "discount" }, 2800, null, null)).toBeNull();
    expect(offerPrice({ mode: "discount" }, null, 1500, null)).toBeNull();
  });

  test("offerPrice preserva o preço convertido só para a mesma referência", () => {
    const converted = { reference: 2800, price: 2381 };
    expect(offerPrice({ mode: "discount", converted }, 2800, 1500, null)).toBe(2381);
    expect(offerPrice({ mode: "discount", converted }, 3000, 1500, null)).toBe(2550);
    expect(offerPrice({ mode: "discount", converted }, null, 1500, null)).toBeNull();
  });

  test("switchMode para desconto converte o preço até a referência", () => {
    expect(switchMode("discount", 2800, 2380)).toStrictEqual({
      mode: "discount",
      input: "15.00",
      converted: { reference: 2800, price: 2380 },
    });
    expect(switchMode("discount", 2800, 2800)).toStrictEqual({
      mode: "discount",
      input: "0.00",
      converted: { reference: 2800, price: 2800 },
    });
    expect(switchMode("discount", 2800, 2801)).toStrictEqual({ mode: "discount", input: "0" });
    expect(switchMode("discount", null, 100)).toStrictEqual({ mode: "discount", input: "0" });
    expect(switchMode("discount", null, 0)).toStrictEqual({ mode: "discount", input: "0" });
    expect(switchMode("discount", 2800, null)).toStrictEqual({ mode: "discount", input: "0" });
  });

  test("switchMode para preço e margem", () => {
    expect(switchMode("price", 2800, 2380)).toStrictEqual({ mode: "price", input: "23.80" });
    expect(switchMode("price", 2800, null)).toStrictEqual({ mode: "price", input: undefined });
    expect(switchMode("margin", 2800, 2380)).toStrictEqual({ mode: "margin", input: undefined });
  });
});

// Taxas, líquido e margem do preço vêm do back: os casos que ficavam aqui estão no SaleOutcomeTest.
test("diferença para a referência", () => {
  expect(negotiate(channel, { mode: "price", input: "20" }, null, null).difference).toBe(800);
  expect(negotiate(channel, { mode: "price", input: "30" }, null, null).difference).toBe(-200);
  expect(negotiate({ ...channel, ref: null }, { mode: "price", input: "20" }, null, null).difference).toBeNull();
  expect(negotiate(channel, { mode: "price", input: "x" }, null, null).difference).toBeNull();
});

describe("negociação", () => {
  const inputs = { method: "m", external: "1.00", stages: [] };

  test("modo preço parte da referência", () => {
    const state = negotiate(channel, { mode: "price" }, { inputs }, null);
    expect(state).toStrictEqual({
      input: "28.00",
      driver: 2800,
      key: JSON.stringify([inputs, "shopee", [2000, 400, 500, 1100], "28.00"]),
      price: 2800,
      terms: { channel: "Shopee", commission: "25.00", tax: "11.00", margin: "28.00", fixedFee: "4.00" },
      complete: true,
      difference: 0,
    });
  });

  test("preço acima de 100,00 vale no modo preço e não no desconto", () => {
    expect(negotiate(channel, { mode: "price", input: "200" }, null, null).driver).toBe(20000);
    expect(negotiate(channel, { mode: "discount", input: "100.01" }, null, null)).toMatchObject({
      driver: null,
      price: null,
      terms: null,
    });
  });

  test("margem usa o preço sugerido só com a mesma chave", () => {
    const offer = { mode: "margin" as const, input: "20" };
    const key = JSON.stringify([null, "shopee", [2000, 400, 500, 1100], "20"]);
    expect(negotiate(channel, offer, null, { key, price: 3500 })).toMatchObject({ key, price: 3500 });
    expect(negotiate(channel, offer, null, { key: key + "x", price: 3500 }).price).toBeNull();
  });

  test("canal incompleto usa a taxa fixa do produto na chave", () => {
    const partial = withRates({ tax: null }, { fixedOverride: 50 });
    expect(negotiate(partial, { mode: "price", input: "10" }, null, null)).toMatchObject({
      key: JSON.stringify([null, "shopee", [2000, 50, 500, null], "10"]),
      terms: null,
      complete: false,
    });
  });
});

describe("targetTerms", () => {
  test("condições enviadas à simulação", () => {
    expect(targetTerms({ ...channel, fixedOverride: 99 }, 1550)).toStrictEqual({
      channel: "Shopee",
      commission: "25.00",
      tax: "11.00",
      margin: "15.50",
      fixedFee: "0.99",
    });
  });

  test.each(["commission", "payment", "tax", "fixed"] as const)("sem %s não há condições", (key) => {
    expect(targetTerms(withRates({ [key]: null }), 1000)).toBeNull();
  });
});

test("visão parcial quando algum campo financeiro está oculto", () => {
  expect(isPartial(channel)).toBe(false);
  expect(isPartial({ ...channel, visibleFields: { costs: true, prices: true, margin: true } })).toBe(false);
  expect(isPartial({ ...channel, visibleFields: { costs: false, prices: true, margin: true } })).toBe(true);
  expect(isPartial({ ...channel, visibleFields: { costs: true, prices: false, margin: true } })).toBe(true);
  expect(isPartial({ ...channel, visibleFields: { costs: true, prices: true, margin: false } })).toBe(true);
});

/** Dia na fábrica, A1-32: o custo por kit recusa antes de enviar o valor acima do teto, com o campo a marcar. */
test("custo por kit: diz de uma vez cada R$/hora e o serviço externo vazio ou acima do teto", () => {
  const over = "1000000000.01";
  const inputs = (rate: string, external: string) => ({
    method: "average",
    external,
    stages: [
      { name: "Corte", rate },
      { name: "Pintura", rate: "0" },
    ],
  });
  const refusal = "Informe um valor de até R$\u00a01.000.000.000,00.";
  expect(costInputsRefusals(inputs("10", "1000000000"))).toEqual({});
  expect(costInputsRefusals(inputs("", ""))).toEqual({
    r0: "Informe o R$/hora.",
    external: "Informe o valor; sem serviço externo, use zero.",
  });
  expect(costInputsRefusals(inputs(over, over))).toEqual({ r0: refusal, external: refusal });
  expect(costInputsRefusals(inputs("10", over))).toEqual({ external: refusal });
});
/** Dia na fábrica, A1-31: a chave do nome do canal, como a do servidor. */
test("o nome do canal compara sem caixa, acento nem espaço nas pontas", () => {
  expect(channelNameKey(" Shópee ")).toBe(channelNameKey("SHOPEE"));
  expect(channelNameKey("Feira")).not.toBe(channelNameKey("Fera"));
});
