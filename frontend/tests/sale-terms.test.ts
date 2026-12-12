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

test("resume só as taxas configuradas e o líquido, arredondando cada percentual ao centavo", () => {
  expect(feeSummary(channel({ commission: null, fixed: null, payment: 250, tax: null }), "10.01")).toBe(
    "Pagamento 2,50%: R$\u00a00,25 · Líquido por unidade: R$\u00a09,76",
  );
  expect(feeSummary(channel({ commission: null, fixed: null, payment: null, tax: null }), "10")).toBe(
    "Líquido por unidade: R$\u00a010,00",
  );
  expect(feeSummary(channel({ commission: 10000, fixed: 500, payment: null, tax: null }), "1")).toBe(
    "Comissão 100,00%: R$\u00a01,00 · Taxa fixa: R$\u00a05,00 · Líquido por unidade: -R$\u00a05,00",
  );
  expect(feeSummary(channel(null), "10")).toBeNull();
  expect(feeSummary(channel({ commission: 1, fixed: 1, payment: 1, tax: 1 }), null)).toBeNull();
  expect(feeSummary(undefined, "10")).toBeNull();
  const all = [{ productId: "p", channels: [channel(null)] }];
  expect(termsOf(all, "p", "c")?.name).toBe("Canal");
  expect(termsOf(all, "x", "c")).toBeUndefined();
});
