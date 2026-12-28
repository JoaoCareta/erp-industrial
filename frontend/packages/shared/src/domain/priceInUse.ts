import type { components } from "../api/schema";
import { formatDate } from "../format/dates";
import { money, moneyText } from "../format/money";

/**
 * Preço por unidade em uso de uma matéria-prima, como Compras o devolve: o da última compra ou o digitado. O produto intermediário com
 * ficha publicada vem como `calculated`, sem valor nem dia: o custo dele sai da ficha, em Custos.
 */
export type PriceInUse = components["schemas"]["PriceInUse"];
/** Preço com valor e dia: o de uma compra ou o digitado. É o que Compras devolve ao gravar, pois o calculado recusa. */
export type SavedPrice = PriceInUse & { unitPrice: string; date: string };

/** O produto intermediário com ficha publicada: nenhum preço de Compras vale para ele, e nenhuma tela oferece alterá-lo. */
export const isCalculated = (price: PriceInUse | null | undefined) => price?.source === "calculated";

const priced = (price: PriceInUse): price is SavedPrice => !isCalculated(price);

/**
 * `R$ 12,50 por PL · compra de 05/12/2026` ou `· digitado em 07/12/2026`; sem compra nem preço digitado, `sem preço`; o
 * produto intermediário com ficha publicada, `custo calculado pela ficha publicada do produto intermediário`.
 */
export function priceInUseText(price: PriceInUse | null | undefined, unit: string): string {
  if (!price) return "sem preço";
  if (!priced(price)) return "custo calculado pela ficha publicada do produto intermediário";
  const source = price.source === "purchase" ? "compra de " : "digitado em ";
  return money(price.unitPrice) + " por " + unit + " · " + source + formatDate(price.date);
}

/** O preço em uso como um campo de preço o mostra (`117,10`); vazio sem preço e no custo calculado pela ficha. */
export const priceField = (price: PriceInUse | null | undefined) =>
  price && priced(price) ? moneyText(price.unitPrice) : "";

/** O retorno de salvar um preço: vale o mais recente, mas no dia de uma compra quem vale é a compra, e a tela diz isso. */
export function priceSavedText(price: SavedPrice): string {
  if (price.source !== "purchase") return "Preço salvo.";
  return "Preço salvo, mas a compra de " + formatDate(price.date) + " continua valendo.";
}
