import { describe, expect, test } from "vitest";
import {
  actualRate,
  asUnits,
  decimal,
  feeAt,
  isPartial,
  isPercent,
  negotiate,
  offerInput,
  offerPrice,
  outcome,
  rateKeys,
  rateLabels,
  settingChanges,
  settingValue,
  switchMode,
  targetTerms,
  type Channel,
} from "../packages/costs/src/domain/pricing";
import { UNIT_PRICE_CENTS, currency, percent, percentageOf, portion } from "../packages/shared/src/format/money";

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
    expect(decimal(123456)).toBe("1234.56");
    expect(decimal(5)).toBe("0.05");
    expect(currency(123456)).toBe("R$ 1.234,56");
    expect(currency(-5n)).toBe("R$ -0,05");
    expect(percent(1550)).toBe("15,50%");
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

  test("feeAt calcula percentuais sobre o preço e repete a taxa fixa", () => {
    expect(feeAt(channel, "commission", 2000)).toBe(400);
    expect(feeAt(channel, "fixed", 2000)).toBe(400);
    expect(feeAt(channel, "fixed", 99999)).toBe(400);
    expect(feeAt(channel, "commission", null)).toBeNull();
    expect(feeAt(withRates({ tax: null }), "tax", 2000)).toBeNull();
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
    expect(settingChanges(channel, keys, reader({ commission: "20", fixed: "4.00", ref: "28.00" }))).toEqual({});
  });

  test("só os campos alterados, inclusive taxa fixa zero e texto vazio", () => {
    const read = reader({ commission: "25.5", fixed: "200.00", ref: "28", fixedOverride: "0" });
    expect(settingChanges(channel, keys, read)).toStrictEqual({ commission: 2550, fixed: 20000, fixedOverride: 0 });
    expect(settingChanges(channel, ["commission"], reader({}))).toStrictEqual({ commission: null });
  });

  test("percentual acima de 100% ou texto inválido anula tudo", () => {
    expect(settingChanges(channel, ["tax"], reader({ tax: "100" }))).toStrictEqual({ tax: 10000 });
    expect(settingChanges(channel, ["tax"], reader({ tax: "100.01" }))).toBeNull();
    expect(settingChanges(channel, ["fixed"], reader({ fixed: "abc" }))).toBeNull();
  });

  test("referência zero é inválida", () => {
    expect(settingChanges(channel, ["ref"], reader({ ref: "0" }))).toBeNull();
    expect(settingChanges(channel, ["ref"], reader({ ref: "0.01" }))).toStrictEqual({ ref: 1 });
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

describe("resultado", () => {
  test("taxas, líquido, margem e diferença para a referência", () => {
    expect(outcome(channel, 2000, "5.00")).toStrictEqual({
      amounts: [400, 400, 100, 220],
      fees: 1120n,
      net: 380n,
      margin: 1900n,
      difference: 800,
    });
  });

  test("sem alguma taxa, custo, preço ou referência", () => {
    expect(outcome(withRates({ payment: null }), 2000, "5.00")).toStrictEqual({
      amounts: [400, 400, null, 220],
      fees: null,
      net: null,
      margin: null,
      difference: 800,
    });
    expect(outcome(channel, 2000, null)).toMatchObject({ fees: 1120n, net: null, margin: null });
    expect(outcome({ ...channel, ref: null }, 2000, "5.00")).toMatchObject({ net: 380n, difference: null });
    expect(outcome(channel, null, "5.00")).toStrictEqual({
      amounts: [null, null, null, null],
      fees: null,
      net: null,
      margin: null,
      difference: null,
    });
  });

  test("preço zero não tem margem", () => {
    expect(outcome(channel, 0, "0")).toStrictEqual({
      amounts: [0, 400, 0, 0],
      fees: 400n,
      net: -400n,
      margin: null,
      difference: 2800,
    });
    expect(outcome(withRates({ fixed: 0 }), 1, "0")).toMatchObject({ net: 1n, margin: 10000n });
  });
});

describe("negociação", () => {
  const inputs = { method: "m", external: "1.00", stages: [] };

  test("modo preço parte da referência", () => {
    const state = negotiate(channel, { mode: "price" }, { inputs, direct: "5.00" }, null);
    expect(state).toStrictEqual({
      input: "28.00",
      driver: 2800,
      key: JSON.stringify([inputs, "shopee", [2000, 400, 500, 1100], "28.00"]),
      price: 2800,
      terms: { channel: "Shopee", commission: "25.00", tax: "11.00", margin: "28.00", fixedFee: "4.00" },
      complete: true,
      amounts: [560, 400, 140, 308],
      fees: 1408n,
      net: 892n,
      margin: 3186n,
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
    expect(negotiate(channel, offer, null, { key, price: 3500 })).toMatchObject({ key, price: 3500, net: null });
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
