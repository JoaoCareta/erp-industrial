import { counted, pluralOf } from "@erp/shared/domain/plural";
import { kits } from "@erp/shared/format/quantity";
import type { Check } from "@erp/shared/ui/entryValues";

export { atMost, firstOf, notBefore } from "@erp/shared/ui/entryValues";

/**
 * A venda acima do disponível de acabados. Os kits em disputa por recontagem ([disputed]) dizem por que o físico não está todo
 * disponível: a venda espera a recontagem da produção (Terceiro dia, T1-16).
 */
export const available = (count: number, disputed = 0) =>
  "Saldo de acabados insuficiente: disponível " +
  kits(count) +
  (disputed > 0
    ? "; " + kits(disputed) + " em disputa " + pluralOf(disputed, "aguarda", "aguardam") + " a recontagem da produção"
    : "") +
  ".";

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
            counted(adjusted, "estornada", "estornadas") +
            " nesta expedição, " +
            counted(inspected, "já inspecionada", "já inspecionadas") +
            ".",
        }
      : null;
  };

/** A inspeção sem nenhuma unidade, aproveitável ou avariada. */
export const someReturned: Check = (values) =>
  Number(values.good) + Number(values.damaged) === 0
    ? { name: "good", text: "Informe ao menos 1 unidade aproveitável ou avariada." }
    : null;
