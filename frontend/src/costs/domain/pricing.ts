import type { components } from "../../shared/api/schema";
import { formatCents, minorUnits } from "../../shared/format/money";

export const rateLabels = { commission: "Comissão", fixed: "Taxa fixa", payment: "Meio de pagamento", tax: "Imposto" };
export type RateKey = keyof typeof rateLabels;
export const rateKeys = Object.keys(rateLabels) as RateKey[];
/** Valores monetários em centavos e percentuais em pontos-base (1% = 100). Nulo é uma taxa não configurada. */
export type Channel = components["schemas"]["ChannelPricing"];
export type CostFields = components["schemas"]["FinancialVisibility"];
export type ChannelPatch = components["schemas"]["ChannelChange"] & components["schemas"]["ProductChannelChange"];
export type WriteChannel = (id: string, patch: ChannelPatch, productSetting?: boolean) => Promise<void>;
/** Negociação levada de Custos para Vendas. Valores em reais. */
export type PreparedSale = {
  productId: string;
  channelId: string;
  channel: string;
  unitPrice: string;
  referencePrice: string | null;
};
export type CostInputs = {
  method: string;
  external: string;
  stages: { name: string; rate: string }[];
  /** Preço digitado por id de material; vale mais que o custo das compras. */
  materials: Record<string, string>;
};
/** Um ajuste da venda: preço final, desconto sobre a referência ou margem desejada. */
export type Offer = {
  mode: "price" | "discount" | "margin";
  input?: string;
  converted?: { reference: number; price: number };
};
/** Um item editável do canal: uma taxa, todas as taxas, a referência ou a taxa fixa do produto. */
export type Setting = RateKey | "rates" | "ref" | "fixedOverride";
export type SingleSetting = Exclude<Setting, "rates">;

export const decimal = (cents: number) => (cents / 100).toFixed(2);
export const currency = (cents: number | bigint) => "R$ " + formatCents(BigInt(cents));
export const percent = (bps: number | bigint) => formatCents(BigInt(bps)) + "%";
export const isPercent = (key: SingleSetting) => key === "commission" || key === "payment" || key === "tax";

export function asUnits(raw: string, max = 999999999999999): number | null {
  if (!/^\d{1,13}(?:\.\d{1,2})?$/.test(raw)) return null;
  const units = Number(minorUnits(raw));
  return units <= max ? units : null;
}

/** Arredonda cada dedução percentual ao centavo mais próximo, inclusive meio centavo exato. */
export function portion(cents: number, bps: number) {
  return Number((BigInt(cents) * BigInt(bps) + 5000n) / 10000n);
}

/** Percentual de uma base positiva, inclusive resultados negativos, com duas casas. */
export function percentageOf(amount: bigint, basis: number) {
  const denominator = BigInt(basis);
  const magnitude = amount < 0n ? -amount : amount;
  const rounded = (magnitude * 10000n + denominator / 2n) / denominator;
  return amount < 0n ? -rounded : rounded;
}

export function actualRate(channel: Channel, key: RateKey) {
  return key === "fixed" ? (channel.fixedOverride ?? channel.rates.fixed) : channel.rates[key];
}

export function feeAt(channel: Channel, key: RateKey, price: number | null) {
  const rate = actualRate(channel, key);
  if (rate === null || price === null) return null;
  return key === "fixed" ? rate : portion(price, rate);
}

export function settingValue(channel: Channel, key: SingleSetting) {
  return key === "ref" || key === "fixedOverride" ? channel[key] : channel.rates[key];
}

/** Só os campos alterados. `null` quando algum valor é inválido; texto vazio volta a ficar pendente. */
export function settingChanges(channel: Channel, keys: readonly SingleSetting[], read: (key: string) => string) {
  const fields: Partial<Record<SingleSetting, number | null>> = {};
  for (const key of keys) {
    const raw = read(key);
    const value = asUnits(raw, isPercent(key) ? 10000 : undefined);
    if (raw !== "" && (value === null || (key === "ref" && value === 0))) return null;
    if (value !== settingValue(channel, key)) fields[key] = value;
  }
  return fields;
}

export const offerInput = (offer: Offer, ref: number | null) =>
  offer.input ?? (offer.mode === "price" && ref !== null ? decimal(ref) : "");

/** Preço desta venda pelo modo escolhido. `target` é o preço sugerido para a margem atual. */
export function offerPrice(offer: Offer, ref: number | null, driver: number | null, target: number | null) {
  if (offer.mode === "price") return driver;
  if (offer.mode === "margin") return target;
  if (offer.converted && offer.converted.reference === ref) return offer.converted.price;
  return driver !== null && ref !== null ? portion(ref, 10000 - driver) : null;
}

/** O percentual exibido tem duas casas: ao passar para desconto, preserva os centavos negociados até a edição. */
export function switchMode(next: Offer["mode"], ref: number | null, price: number | null): Offer {
  if (next === "discount" && ref !== null && price !== null && price <= ref) {
    const discount = Number(percentageOf(BigInt(ref - price), ref));
    return { mode: next, input: decimal(discount), converted: { reference: ref, price } };
  }
  if (next === "price") return { mode: next, input: price === null ? undefined : decimal(price) };
  return { mode: next, input: next === "discount" ? "0" : undefined };
}

/** Taxas, resultado e margem por unidade. Sem preço, custo ou alguma taxa, o resultado fica indisponível. */
export function outcome(channel: Channel, price: number | null, direct: string | null) {
  const amounts = rateKeys.map((key) => feeAt(channel, key, price));
  const fees = amounts.every((v) => v !== null) ? amounts.reduce((sum, v) => sum + BigInt(v ?? 0), 0n) : null;
  const net = price !== null && direct !== null && fees !== null ? BigInt(price) - minorUnits(direct) - fees : null;
  const margin = net !== null && price !== null && price > 0 ? percentageOf(net, price) : null;
  const difference = price !== null && channel.ref !== null ? channel.ref - price : null;
  return { amounts, fees, net, margin, difference };
}

export type Target = { key: string; price: number | null };

/**
 * Estado da negociação de um canal. `key` identifica custo, canal, taxas e margem: um preço sugerido só vale
 * enquanto nada disso mudar.
 */
export function negotiate(
  channel: Channel,
  offer: Offer,
  cost: { inputs: CostInputs; direct: string | null } | null,
  target: Target | null,
) {
  const input = offerInput(offer, channel.ref);
  // "599." é a vírgula recém-digitada: o campo a mantém, o cálculo a ignora.
  const driver = asUnits(input.replace(/\.$/, ""), offer.mode === "price" ? undefined : 10000);
  const rates = rateKeys.map((key) => actualRate(channel, key));
  const key = JSON.stringify([cost?.inputs ?? null, channel.id, rates, input]);
  const price = offerPrice(offer, channel.ref, driver, target?.key === key ? target.price : null);
  const terms = driver === null ? null : targetTerms(channel, driver);
  const complete = rates.every((v) => v !== null);
  return { input, driver, key, price, terms, complete, ...outcome(channel, price, cost?.direct ?? null) };
}

/** Condições do canal enviadas à simulação para sugerir o preço da margem desejada. */
export function targetTerms(channel: Channel, margin: number) {
  const { commission, payment, tax } = channel.rates;
  const fixed = actualRate(channel, "fixed");
  if (commission === null || payment === null || tax === null || fixed === null) return null;
  return {
    channel: channel.name,
    commission: decimal(commission + payment),
    tax: decimal(tax),
    margin: decimal(margin),
    fixedFee: decimal(fixed),
  };
}

export const isPartial = (channel: Channel) => {
  const visible = channel.visibleFields;
  return visible !== undefined && !(visible.costs && visible.prices && visible.margin);
};
