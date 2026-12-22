import { expect, test } from "vitest";
import {
  atMost,
  available,
  firstOf,
  notBefore,
  someReturned,
  withinAdjusted,
} from "../packages/sales/src/domain/refusals";

/** Dia na fábrica, A1-37: as recusas que Vendas dá antes de enviar, com o número e o campo. */
test("a data não pode ficar antes da data de origem; no mesmo dia, ou vazia, segue", () => {
  const check = notBefore("date", "do estorno", "2026-11-24", "da expedição");
  expect(check({ date: "2026-11-23" })).toEqual({
    name: "date",
    text: "A data do estorno não pode ser anterior à data da expedição (24/11/2026).",
  });
  expect(check({ date: "2026-11-24" })).toBeNull();
  expect(check({ date: "" })).toBeNull();
});

test("a quantidade acima do limite diz quanto cabe; no limite, segue", () => {
  const check = atMost("quantity", 2, available);
  expect(check({ quantity: "3" })).toEqual({
    name: "quantity",
    text: "Saldo de acabados insuficiente: disponível 2 unidades.",
  });
  expect(check({ quantity: "2" })).toBeNull();
  expect(atMost("quantity", 1, available)({ quantity: "2" })?.text).toBe(
    "Saldo de acabados insuficiente: disponível 1 unidade.",
  );
  // Terceiro dia, T1-16: com kits em disputa por recontagem, a recusa diz por que o físico não está disponível.
  expect(available(0, 12)).toBe(
    "Saldo de acabados insuficiente: disponível 0 unidades; 12 unidades em disputa aguardam a recontagem da produção.",
  );
  expect(available(2, 1)).toBe(
    "Saldo de acabados insuficiente: disponível 2 unidades; 1 unidade em disputa aguarda a recontagem da produção.",
  );
});

test("a inspeção pede ao menos um kit, e a primeira recusa da lista vale", () => {
  expect(someReturned({ good: "0", damaged: "0" })).toEqual({
    name: "good",
    text: "Informe ao menos 1 unidade aproveitável ou avariada.",
  });
  expect(someReturned({ good: "0", damaged: "1" })).toBeNull();
  const date = notBefore("date", "da inspeção", "2026-11-24", "da expedição");
  expect(firstOf(date, someReturned)({ date: "2026-11-23", good: "0", damaged: "0" })?.name).toBe("date");
  expect(firstOf(date, someReturned)({ date: "2026-11-24", good: "0", damaged: "0" })?.name).toBe("good");
  expect(firstOf(date, someReturned)({ date: "2026-11-24", good: "1", damaged: "0" })).toBeNull();
});

/** Dia na fábrica, A1-36: a inspeção física cabe só nos kits estornados que ainda não foram inspecionados. */
test("a inspeção cabe nos kits estornados ainda não inspecionados, contando os avariados", () => {
  expect(withinAdjusted(3, 2)({ good: "1", damaged: "1" })).toEqual({
    name: "good",
    text: "A inspeção cabe até 1 unidade: 3 estornadas nesta expedição, 2 já inspecionadas.",
  });
  expect(withinAdjusted(3, 2)({ good: "0", damaged: "1" })).toBeNull();
  expect(withinAdjusted(1, 1)({ good: "1", damaged: "0" })?.text).toBe(
    "A inspeção cabe até 0 unidades: 1 estornada nesta expedição, 1 já inspecionada.",
  );
  // As inspeções antigas podem passar dos estornados: o que cabe nunca fica negativo.
  expect(withinAdjusted(1, 3)({ good: "1", damaged: "0" })?.text).toMatch(/^A inspeção cabe até 0 unidades/);
});
