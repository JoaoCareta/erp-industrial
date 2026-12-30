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
 * Taxas do canal sobre o preço digitado e o que sobra por unidade. Sem alguma taxa configurada, o líquido fica
 * indisponível e o resumo diz qual falta, como o `SalesChannel.outcome` do servidor. `null` quando não há preço válido
 * ou as taxas estão ocultas.
 */
export function feeSummary(terms: SaleChannelTerms | undefined, price: string | null): string | null {
  const rates = terms?.rates;
  if (!rates || price === null) return null;
  const cents = minorUnits(price);
  const lines: [string, bigint][] = [];
  const missing: string[] = [];
  const add = (kind: string, rate: number | null | undefined, line: (rate: number) => [string, bigint]) => {
    if (rate == null) missing.push(kind);
    else lines.push(line(rate));
  };
  const share = (label: string, kind: string, rate: number | null | undefined) =>
    add(kind, rate, (bps) => [label + " " + percent(bps), portion(cents, bps)]);
  share("Comissão", "de comissão", rates.commission);
  share("Pagamento", "de pagamento", rates.payment);
  share("Imposto", "de imposto", rates.tax);
  add("fixa", rates.fixed, (fixed) => ["Taxa fixa", BigInt(fixed)]);
  const fees = lines.map(([, fee]) => fee);
  const net = missing.length ? unavailable(missing) : "Líquido por unidade: " + currency(netOf(cents, fees));
  return [...lines.map(([label, fee]) => label + ": " + currency(fee)), net].join(" · ");
}

function unavailable(missing: string[]): string {
  const last = missing.at(-1);
  const which =
    missing.length === 1 ? "falta a taxa " + last : "faltam as taxas " + missing.slice(0, -1).join(", ") + " e " + last;
  return "Líquido indisponível: " + which;
}
