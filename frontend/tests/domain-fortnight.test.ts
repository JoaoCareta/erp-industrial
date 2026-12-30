import { describe, expect, test } from "vitest";
import {
  areaCount,
  dayAfter,
  dayMonth,
  suggestionText,
  trendText,
  whyLines,
  whyTitle,
} from "../packages/planning/src/domain/fortnight";
import { displayRounded, signedPercent, subtract } from "../packages/shared/src/format/quantity";
import { fortnightItem, fortnightView } from "./support/fortnight";

const kunai = fortnightItem({
  id: "kunai",
  name: "Kunai",
  total: "84",
  trend: { direction: "up", change: "0.276786", slope: "0.221429" },
  forecast: "107",
  demand: "137",
  free: "38",
  inProduction: "30",
  suggestion: "69",
  sources: [{ id: "ninja", name: "Kit Ninja", quantity: "30" }],
});
const mdf = fortnightItem({
  id: "mdf",
  name: "Placa MDF 3 mm",
  unit: "pl",
  total: "39",
  demand: "8.5",
  free: "6",
  suggestion: "2.5",
  sources: [
    { id: "preta", name: "Placa pintada preta", quantity: "8.25" },
    { id: "cabo", name: "Cabo da kunai", quantity: "0.25" },
  ],
});
const view = fortnightView({
  materials: [mdf],
  parts: [
    fortnightItem({ id: "lamina", name: "Lâmina da kunai", sources: [{ id: "kunai", name: "Kunai", quantity: "69" }] }),
    fortnightItem({ id: "cabo", name: "Cabo da kunai", sources: [{ id: "kunai", name: "Kunai", quantity: "69" }] }),
  ],
  products: [kunai],
  bundles: [fortnightItem({ id: "ninja", name: "Kit Ninja", suggestion: "15" })],
});

describe("números da quinzena", () => {
  test("arredonda meia para cima, sem ponto flutuante, e divide pela quinzena", () => {
    expect(displayRounded("1.2625", 2)).toBe("1,26");
    expect(displayRounded("1.265", 2)).toBe("1,27");
    expect(displayRounded("1234567.5", 0)).toBe("1.234.568");
    expect(displayRounded("84", 1, 15)).toBe("5,6");
    expect(displayRounded("-2.5", 2)).toBe("-2,50");
    expect(displayRounded("-0.004", 2)).toBe("0,00");
  });
  test("a variação é inteira, com sinal e o menos tipográfico", () => {
    expect(signedPercent("0.276786")).toBe("+28%");
    expect(signedPercent("-0.35")).toBe("−35%");
    expect(signedPercent("0.005")).toBe("+1%");
    expect(signedPercent("-0.004")).toBe("+0%");
    expect(signedPercent("0")).toBe("+0%");
  });
  test("a falta subtrai exato, sem ponto flutuante, e fica negativa quando sobra", () => {
    expect(subtract("18.9", "0", "4")).toBe("14.900000");
    expect(subtract("0.3", "0.1", "0.2")).toBe("0.000000");
    expect(subtract("2", "6")).toBe("-4.000000");
    expect(subtract("0.000001", "0.000002")).toBe("-0.000001");
    // Da sétima casa em diante é cortado, como o saldo do estoque.
    expect(subtract("1.1234567", "0")).toBe("1.123456");
  });
  test("datas do período no dia e mês, com a virada do ano", () => {
    expect(dayMonth("2026-12-07")).toBe("07/12");
    expect(dayAfter("2026-12-31")).toBe("2027-01-01");
  });
});

describe("textos das áreas", () => {
  test("a tendência diz a seta, a palavra e a variação", () => {
    expect(trendText({ direction: "up", change: "0.276786" })).toEqual({
      arrow: "↑",
      word: "subindo",
      percent: "+28%",
    });
    expect(trendText({ direction: "down", change: "-0.35" })).toEqual({ arrow: "↓", word: "caindo", percent: "−35%" });
    expect(trendText({ direction: "steady", change: "0.01" })).toEqual({ arrow: "→", word: "estável", percent: "+1%" });
  });
  test("a sugestão fala o verbo da área, com unidade só na matéria-prima e no produto intermediário", () => {
    expect(suggestionText("materials", mdf)).toBe("Comprar 2,50 pl");
    expect(suggestionText("products", kunai)).toBe("Produzir 69");
    expect(suggestionText("bundles", fortnightItem({ suggestion: "15" }))).toBe("Montar 15");
    expect(suggestionText("parts", fortnightItem({ suggestion: "0" }))).toBeNull();
  });
  test("a contagem diz quantos pedem ação, ou tudo em dia", () => {
    expect(areaCount("materials", [mdf, fortnightItem()])).toBe("1 a comprar");
    expect(areaCount("bundles", [fortnightItem()])).toBe("tudo em dia");
  });
});

describe("por que", () => {
  test("o produto conta a venda, a tendência, os kits, o que tem e o que pede", () => {
    expect(whyTitle("products", kunai)).toBe("Por que produzir 69 Kunai?");
    expect(whyLines("products", kunai, view)).toEqual([
      "Vendeu 84 de 07/12 a 21/12, média de 5,6 por dia, subindo 0,22 por dia.",
      "Se a tendência se mantiver, vende 107 de 22/12 a 05/01.",
      "Os kits a montar pedem mais 30 (30 para montar 15 Kit Ninja).",
      "Precisa de 137. Tem 38 livres e 30 em produção nas OS abertas.",
      "Produzir 69. Isso pede 69 Lâmina da kunai, 69 Cabo da kunai.",
    ]);
  });
  test("a matéria-prima conta o que as fichas pedem; o uso é só referência", () => {
    expect(whyTitle("materials", mdf)).toBe("Por que comprar 2,50 pl de Placa MDF 3 mm?");
    expect(whyLines("materials", mdf, view)).toEqual([
      "O que vai ser produzido na quinzena pede 8,50 pl: 8,25 pl para Placa pintada preta, 0,25 pl para Cabo da kunai.",
      "Tem 6,00 pl livres.",
      "Comprar 2,50 pl.",
      "O uso dos últimos 15 dias (39,00 pl) aparece só como referência: a conta vem das fichas.",
    ]);
  });
  test("fora da matéria-prima a OS produz inteiro; a ficha diz quanto de cada material", () => {
    const painted = fortnightItem({
      id: "preta",
      name: "Placa pintada preta",
      unit: "pl",
      demand: "18.9",
      free: "0",
      inProduction: "4",
      suggestion: "15",
    });
    const sheets = fortnightView({
      materials: [fortnightItem({ ...mdf, sources: [{ id: "preta", name: "Placa pintada preta", quantity: "15" }] })],
      intermediateProducts: [painted],
    });
    expect(whyLines("intermediateProducts", painted, sheets)[2]).toBe(
      "Produzir 15,00 pl: faltam 14,90 pl, e a OS produz unidades inteiras. Isso pede 15,00 pl de Placa MDF 3 mm.",
    );
    const exact = { ...painted, demand: "19" };
    expect(whyLines("intermediateProducts", exact, sheets)[2]).toBe(
      "Produzir 15,00 pl. Isso pede 15,00 pl de Placa MDF 3 mm.",
    );
  });
  test("o item em dia diz por quê, e o kit fala em montagem", () => {
    const calm = {
      ...kunai,
      suggestion: "0",
      sources: [],
      trend: { direction: "down" as const, change: "-0.1", slope: "-0.5" },
    };
    expect(whyTitle("bundles", calm)).toBe("Por que Kunai está em dia?");
    expect(whyLines("bundles", calm, view)).toEqual([
      "Vendeu 84 de 07/12 a 21/12, média de 5,6 por dia, caindo 0,50 por dia.",
      "Se a tendência se mantiver, vende 107 de 22/12 a 05/01.",
      "Precisa de 137. Tem 38 livres e 30 em montagem.",
      "Em dia: o livre e o que está a caminho cobrem a quinzena.",
    ]);
    const unused = { ...mdf, sources: [], suggestion: "0", inProduction: "2" };
    expect(whyLines("intermediateProducts", unused, view).slice(0, 3)).toEqual([
      "Nada do que vai ser produzido na quinzena pede Placa MDF 3 mm.",
      "Tem 6,00 pl livres e 2,00 pl em produção.",
      "Em dia: o livre cobre o que as fichas pedem.",
    ]);
  });
});
