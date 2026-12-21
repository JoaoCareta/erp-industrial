import type { components } from "@erp/shared/api/schema";
import {
  UNIT_PRICE_CENTS,
  WHOLE_BPS,
  bpsDecimal,
  centsDecimal,
  currency,
  discountCents,
  discountOf,
  discounted,
  minorUnits,
} from "@erp/shared/format/money";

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
export type CostInputs = { method: string; external: string; stages: { name: string; rate: string }[] };
/** Um ajuste da venda: preço final, desconto sobre a referência ou margem desejada. */
export type Offer = {
  mode: "price" | "discount" | "margin";
  input?: string;
  converted?: { reference: number; price: number };
};
/** A chave do nome do canal, como a do servidor (`Text.key`): sem caixa, sem acento e sem espaço nas pontas. */
export const channelNameKey = (name: string) =>
  name
    .normalize("NFKC")
    .trim()
    .normalize("NFD")
    .replaceAll(/\p{M}+/gu, "")
    .toLocaleLowerCase("pt-BR");
/** Um item editável do canal: uma taxa, todas as taxas, a referência ou a taxa fixa do produto. */
export type Setting = RateKey | "rates" | "ref" | "fixedOverride";
export type SingleSetting = Exclude<Setting, "rates">;

export const isPercent = (key: SingleSetting) => key === "commission" || key === "payment" || key === "tax";

/** Texto em reais com até duas casas, em centavos, até [max] (por padrão, o teto do preço unitário do back). */
export function asUnits(raw: string, max = UNIT_PRICE_CENTS): number | null {
  if (!/^\d{1,13}(?:\.\d{1,2})?$/.test(raw)) return null;
  const units = Number(minorUnits(raw));
  return units <= max ? units : null;
}

/** O valor acima do teto: o percentual passa de 100% ou o valor em reais, do teto do preço unitário. */
export const limitRefusal = (percentage: boolean) =>
  percentage ? "Informe um percentual de até 100%." : "Informe um valor de até " + currency(UNIT_PRICE_CENTS) + ".";

/**
 * O primeiro valor do custo por unidade acima do teto do preço unitário (o R$/hora de uma etapa, campo `r{i}`, ou o
 * serviço externo), com o campo a marcar e o motivo; nulo quando tudo cabe e a simulação pode ser enviada.
 */
export function costInputsRefusal({ stages, external }: CostInputs): { field: string; text: string } | null {
  const over = (value: string) => value !== "" && asUnits(value) === null;
  const stage = stages.findIndex((s) => over(s.rate));
  if (stage >= 0) return { field: "r" + stage, text: limitRefusal(false) };
  return over(external) ? { field: "external", text: limitRefusal(false) } : null;
}

/** O campo do canal mantém o "-" digitado e recusa o negativo com a frase (Terceiro dia, Q1-05). */
const negativeRefusal = (percentage: boolean) =>
  percentage ? "Informe um percentual sem o sinal de menos." : "Informe um valor sem o sinal de menos.";

const REFERENCE_REFUSAL = "Informe um preço de referência maior que zero.";

export function actualRate(channel: Channel, key: RateKey) {
  return key === "fixed" ? (channel.fixedOverride ?? channel.rates.fixed) : channel.rates[key];
}

export function settingValue(channel: Channel, key: SingleSetting) {
  return key === "ref" || key === "fixedOverride" ? channel[key] : channel.rates[key];
}

/** A recusa no editor do canal: o campo, para marcá-lo (`rates` quando ela vale para as taxas juntas), e o motivo. */
export type SettingRefusal = { refused: Setting; text: string };

/** Só os campos alterados, ou a recusa do primeiro valor inválido; texto vazio volta a ficar pendente. */
export function settingChanges(
  channel: Channel,
  keys: readonly SingleSetting[],
  read: (key: string) => string,
): Partial<Record<SingleSetting, number | null>> | SettingRefusal {
  const fields: Partial<Record<SingleSetting, number | null>> = {};
  for (const key of keys) {
    const raw = read(key);
    if (raw.startsWith("-")) return { refused: key, text: negativeRefusal(isPercent(key)) };
    const value = asUnits(raw, isPercent(key) ? WHOLE_BPS : undefined);
    if (raw !== "" && value === null) return { refused: key, text: limitRefusal(isPercent(key)) };
    if (key === "ref" && value === 0) return { refused: key, text: REFERENCE_REFUSAL };
    if (value !== settingValue(channel, key)) fields[key] = value;
  }
  return fields;
}

export const offerInput = (offer: Offer, ref: number | null) =>
  offer.input ?? (offer.mode === "price" && ref !== null ? centsDecimal(ref) : "");

/** Preço desta venda pelo modo escolhido. `target` é o preço sugerido para a margem atual. */
export function offerPrice(offer: Offer, ref: number | null, driver: number | null, target: number | null) {
  if (offer.mode === "price") return driver;
  if (offer.mode === "margin") return target;
  if (ref !== null && offer.converted?.reference === ref) return offer.converted.price;
  return driver !== null && ref !== null ? Number(discounted(ref, driver)) : null;
}

/** O percentual exibido tem duas casas: ao passar para desconto, preserva os centavos negociados até a edição. */
export function switchMode(next: Offer["mode"], ref: number | null, price: number | null): Offer {
  if (next === "discount" && ref !== null && price !== null && price <= ref) {
    const discount = Number(discountOf(ref, price));
    return { mode: next, input: centsDecimal(discount), converted: { reference: ref, price } };
  }
  if (next === "price") return { mode: next, input: price === null ? undefined : centsDecimal(price) };
  return { mode: next, input: next === "discount" ? "0" : undefined };
}

export type Target = { key: string; price: number | null };

/**
 * Estado da negociação de um canal. `key` identifica custo, canal, taxas e margem: um preço sugerido só vale
 * enquanto nada disso mudar. Taxas, líquido e margem do preço vêm do back (`saleOutcome`).
 */
export function negotiate(channel: Channel, offer: Offer, cost: { inputs: CostInputs } | null, target: Target | null) {
  const input = offerInput(offer, channel.ref);
  // "599." é a vírgula recém-digitada: o campo a mantém, o cálculo a ignora.
  const driver = asUnits(input.replace(/\.$/, ""), offer.mode === "price" ? undefined : WHOLE_BPS);
  const rates = rateKeys.map((key) => actualRate(channel, key));
  const key = JSON.stringify([cost?.inputs ?? null, channel.id, rates, input]);
  const price = offerPrice(offer, channel.ref, driver, target?.key === key ? target.price : null);
  const terms = driver === null ? null : targetTerms(channel, driver);
  const complete = rates.every((v) => v !== null);
  const difference = price !== null && channel.ref !== null ? discountCents(channel.ref, price) : null;
  return { input, driver, key, price, terms, complete, difference };
}

/** Condições do canal enviadas à simulação para sugerir o preço da margem desejada. */
export function targetTerms(channel: Channel, margin: number) {
  const { commission, payment, tax } = channel.rates;
  const fixed = actualRate(channel, "fixed");
  if (commission === null || payment === null || tax === null || fixed === null) return null;
  return {
    channel: channel.name,
    commission: bpsDecimal(commission, payment),
    tax: bpsDecimal(tax),
    margin: bpsDecimal(margin),
    fixedFee: centsDecimal(fixed),
  };
}

export const isPartial = (channel: Channel) => {
  const visible = channel.visibleFields;
  return visible !== undefined && !(visible.costs && visible.prices && visible.margin);
};
