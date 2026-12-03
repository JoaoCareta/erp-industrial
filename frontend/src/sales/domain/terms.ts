import { formatCents, minorUnits } from "../../shared/format/money";
import type { ProductChannelTerms, SaleChannelTerms } from "../api";

export function termsOf(
  all: ProductChannelTerms[],
  productId?: string,
  channelId?: string,
): SaleChannelTerms | undefined {
  return all.find((p) => p.productId === productId)?.channels.find((c) => c.id === channelId);
}

const real = (cents: bigint) => "R$ " + formatCents(cents);
const percent = (bps: number) => formatCents(BigInt(bps)) + "%";
/** Percentual sobre o preço, arredondado ao centavo mais próximo, como na ficha de custos. */
const share = (cents: bigint, bps: number) => (cents * BigInt(bps) + 5000n) / 10000n;

/**
 * Taxas do canal sobre o preço digitado e o que sobra por unidade. Taxa não configurada fica de fora;
 * `null` quando não há preço válido ou as taxas estão ocultas.
 */
export function feeSummary(terms: SaleChannelTerms | undefined, price: string | null): string | null {
  const rates = terms?.rates;
  if (!rates || price === null) return null;
  const cents = minorUnits(price);
  const lines: [string, bigint][] = [];
  if (rates.commission != null) lines.push(["Comissão " + percent(rates.commission), share(cents, rates.commission)]);
  if (rates.payment != null) lines.push(["Pagamento " + percent(rates.payment), share(cents, rates.payment)]);
  if (rates.tax != null) lines.push(["Imposto " + percent(rates.tax), share(cents, rates.tax)]);
  if (rates.fixed != null) lines.push(["Taxa fixa", BigInt(rates.fixed)]);
  const net = lines.reduce((rest, [, fee]) => rest - fee, cents);
  return [...lines.map(([label, fee]) => label + ": " + real(fee)), "Líquido por unidade: " + real(net)].join(" · ");
}
