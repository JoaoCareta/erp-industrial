import type { components } from "../api/schema";
import { formatDate } from "../format/dates";
import { money } from "../format/money";

/** Preço por unidade em uso de uma matéria-prima, como Compras o devolve: o da última compra ou o digitado. */
export type PriceInUse = components["schemas"]["PriceInUse"];

/** `R$ 12,50 por PL · compra de 05/12/2026` ou `· digitado em 07/12/2026`; sem compra nem preço digitado, `sem preço`. */
export function priceInUseText(price: PriceInUse | null | undefined, unit: string): string {
  if (!price) return "sem preço";
  const source = price.source === "purchase" ? "compra de " : "digitado em ";
  return money(price.unitPrice) + " por " + unit + " · " + source + formatDate(price.date);
}

/** O retorno de salvar um preço: vale o mais recente, mas no dia de uma compra quem vale é a compra, e a tela diz isso. */
export function priceSavedText(price: PriceInUse): string {
  if (price.source !== "purchase") return "Preço salvo.";
  return "Preço salvo, mas a compra de " + formatDate(price.date) + " continua valendo.";
}
