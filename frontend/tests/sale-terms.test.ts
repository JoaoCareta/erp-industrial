import { expect, test } from "vitest";
import { feeSummary, termsOf } from "../packages/sales/src/domain/terms";

const channel = (
  rates: { commission: number | null; fixed: number | null; payment: number | null; tax: number | null } | null,
) => ({
  id: "c",
  name: "Canal",
  price: "10.00",
  rates,
});

test("resume as taxas e o líquido, arredondando cada percentual ao centavo", () => {
  expect(feeSummary(channel({ commission: 0, fixed: 0, payment: 250, tax: 0 }), "10.01")).toBe(
    "Comissão 0,00%: R$\u00a00,00 · Pagamento 2,50%: R$\u00a00,25 · Imposto 0,00%: R$\u00a00,00 · " +
      "Taxa fixa: R$\u00a00,00 · Líquido por unidade: R$\u00a09,76",
  );
  expect(feeSummary(channel({ commission: 10000, fixed: 500, payment: 0, tax: 0 }), "1")).toBe(
    "Comissão 100,00%: R$\u00a01,00 · Pagamento 0,00%: R$\u00a00,00 · Imposto 0,00%: R$\u00a00,00 · " +
      "Taxa fixa: R$\u00a05,00 · Líquido por unidade: -R$\u00a05,00",
  );
  expect(feeSummary(channel(null), "10")).toBeNull();
  expect(feeSummary(channel({ commission: 1, fixed: 1, payment: 1, tax: 1 }), null)).toBeNull();
  expect(feeSummary(undefined, "10")).toBeNull();
  const all = [{ productId: "p", channels: [channel(null)] }];
  expect(termsOf(all, "p", "c")?.name).toBe("Canal");
  expect(termsOf(all, "x", "c")).toBeUndefined();
});

test("never shows a net amount with a missing rate", () => {
  expect(feeSummary(channel({ commission: 2000, fixed: 400, payment: 250, tax: null }), "10")).toBe(
    "Comissão 20,00%: R$\u00a02,00 · Pagamento 2,50%: R$\u00a00,25 · Taxa fixa: R$\u00a04,00 · " +
      "Líquido indisponível: falta a taxa de imposto",
  );
  expect(feeSummary(channel({ commission: 2000, fixed: null, payment: 250, tax: 1100 }), "10")).toMatch(
    / · Líquido indisponível: falta a taxa fixa$/,
  );
  expect(feeSummary(channel({ commission: null, fixed: 400, payment: null, tax: null }), "10")).toBe(
    "Taxa fixa: R$\u00a04,00 · Líquido indisponível: faltam as taxas de comissão, de pagamento e de imposto",
  );
});
