import { expect, test } from "vitest";
import { accountText, decisionText } from "../packages/planning/src/domain/replenishment";
import { fortnightSummary } from "../packages/planning/src/domain/summary";
import { fortnightItem, fortnightView } from "./support/fortnight";

const pending = (id: string) => fortnightItem({ id, name: id, suggestion: "2" });
const calm = (id: string) => fortnightItem({ id, name: id, suggestion: "0" });

test("a quinzena numa frase: o que pede ação, por área, e o resto em dia", () => {
  expect(fortnightSummary(fortnightView({}))).toBe("Tudo em dia: nada a comprar, produzir ou montar.");
  expect(fortnightSummary(fortnightView({ materials: [pending("a"), pending("b"), calm("c")] }))).toBe(
    "2 matérias-primas a comprar. O resto está em dia.",
  );
  expect(fortnightSummary(fortnightView({ parts: [pending("a")], bundles: [pending("b")] }))).toBe(
    "1 peça a produzir e 1 kit a montar.",
  );
});

const result = { id: "m", name: "MDF", consumed: "15", physical: "4", available: "2.5", unit: "PL", reorder: true };

test("a reposição responde primeiro quanto falta, no saldo e no limite pedidos", () => {
  expect(decisionText(result, { basis: "physical", threshold: null })).toBe("Repor: faltam 11 PL.");
  expect(decisionText(result, { basis: "available", threshold: null })).toBe("Repor: faltam 12,5 PL.");
  expect(decisionText(result, { basis: "physical", threshold: "5" })).toBe("Repor: falta 1 PL.");
  // Com limite, o servidor pede reposição também no saldo igual a ele: não há quantidade que falte.
  expect(decisionText(result, { basis: "physical", threshold: "4" })).toBe("Repor: o saldo já está no limite.");
  expect(decisionText({ ...result, reorder: false }, { basis: "physical", threshold: null })).toBe(
    "Saldo suficiente: não precisa repor.",
  );
});

test("a conta da reposição diz o consumo, os dois saldos e o limite", () => {
  expect(accountText(result, { basis: "physical", threshold: null })).toBe(
    "Consumo no período: 15 PL · Físico: 4 PL · Disponível: 2,5 PL · Limite: consumo do período",
  );
  expect(accountText(result, { basis: "physical", threshold: "20" })).toMatch(/Limite: 20 PL$/);
});
