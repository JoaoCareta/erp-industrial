import { counted } from "@erp/shared/domain/plural";
import { kits } from "@erp/shared/format/quantity";
import type { Check } from "@erp/shared/ui/entryValues";

export { atMost, firstOf, notBefore } from "@erp/shared/ui/entryValues";

/** A venda acima do disponível de acabados. */
export const available = (count: number) => "Saldo de acabados insuficiente: disponível " + kits(count) + ".";

/** O inventário inicial é lançado uma vez por produto; o que já tem saldo inicial só se corrige pela administração. */
export const openingTaken =
  (openings: Map<string, number>): Check =>
  (values) => {
    const opening = openings.get(values.productId) ?? 0;
    return opening > 0
      ? {
          name: "productId",
          text:
            "O inventário inicial deste produto já foi registrado (" +
            kits(opening) +
            "); a correção é com a administração.",
        }
      : null;
  };

/**
 * A inspeção física cabe só nos kits estornados da remessa que ainda não foram inspecionados ([adjusted] − [inspected]),
 * contando aproveitáveis e avariados (Dia na fábrica, A1-36). O servidor recusa o mesmo.
 */
export const withinAdjusted =
  (adjusted: number, inspected: number): Check =>
  (values) => {
    const room = Math.max(adjusted - inspected, 0);
    return Number(values.good) + Number(values.damaged) > room
      ? {
          name: "good",
          text:
            "A inspeção cabe até " +
            kits(room) +
            ": " +
            counted(adjusted, "estornado", "estornados") +
            " nesta expedição, " +
            counted(inspected, "já inspecionado", "já inspecionados") +
            ".",
        }
      : null;
  };

/** A inspeção sem nenhum kit, aproveitável ou avariado. */
export const someReturned: Check = (values) =>
  Number(values.good) + Number(values.damaged) === 0
    ? { name: "good", text: "Informe ao menos 1 kit aproveitável ou avariado." }
    : null;
