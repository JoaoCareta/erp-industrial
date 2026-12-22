import { pluralOf } from "@erp/shared/domain/plural";
import { displayQuantity, subtract } from "@erp/shared/format/quantity";
import type { ReplenishmentResult } from "../api";

/** O que a pessoa pediu na simulação: o saldo comparado e o limite; sem [threshold], o limite é o consumo do período. */
export type ReplenishmentQuery = { basis: string; threshold: string | null };

/** A resposta primeiro, com a quantidade que falta para chegar ao limite: "Repor: faltam 11 C-PL". */
export function decisionText(value: ReplenishmentResult, { basis, threshold }: ReplenishmentQuery): string {
  if (!value.reorder) return "Saldo suficiente: não precisa repor.";
  const missing = subtract(threshold ?? value.consumed, basis === "available" ? value.available : value.physical);
  if (Number(missing) <= 0) return "Repor: o saldo já está no limite.";
  return `Repor: ${pluralOf(Number(missing), "falta", "faltam")} ${displayQuantity(missing, value.unit)}.`;
}

/** A conta da resposta. */
export function accountText(value: ReplenishmentResult, { threshold }: ReplenishmentQuery): string {
  const shown = (quantity: string) => displayQuantity(quantity, value.unit);
  return [
    "Consumo no período: " + shown(value.consumed),
    "Físico: " + shown(value.physical),
    "Disponível: " + shown(value.available),
    "Limite: " + (threshold ? shown(threshold) : "consumo do período"),
  ].join(" · ");
}
