import { currency, minorUnits, netOf, percent, portion } from "@erp/shared/format/money";
import type { ProductChannelTerms, SaleChannelTerms } from "../api";

export function termsOf(
  all: ProductChannelTerms[],
  productId?: string,
  channelId?: string,
): SaleChannelTerms | undefined {
  return all.find((p) => p.productId === productId)?.channels.find((c) => c.id === channelId);
}

/**
 * Taxas do canal sobre o preço digitado e o que sobra por unidade. Taxa não configurada fica de fora;
 * `null` quando não há preço válido ou as taxas estão ocultas.
 */
export function feeSummary(terms: SaleChannelTerms | undefined, price: string | null): string | null {
  const rates = terms?.rates;
  if (!rates || price === null) return null;
  const cents = minorUnits(price);
  const lines: [string, bigint][] = [];
  if (rates.commission != null) lines.push(["Comissão " + percent(rates.commission), portion(cents, rates.commission)]);
  if (rates.payment != null) lines.push(["Pagamento " + percent(rates.payment), portion(cents, rates.payment)]);
  if (rates.tax != null) lines.push(["Imposto " + percent(rates.tax), portion(cents, rates.tax)]);
  if (rates.fixed != null) lines.push(["Taxa fixa", BigInt(rates.fixed)]);
  const net = netOf(
    cents,
    lines.map(([, fee]) => fee),
  );
  return [...lines.map(([label, fee]) => label + ": " + currency(fee)), "Líquido por unidade: " + currency(net)].join(
    " · ",
  );
}
