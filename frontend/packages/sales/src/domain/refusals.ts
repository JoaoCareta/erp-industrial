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
 * O inventário inicial é lançado uma vez por produto, mesmo com 0 kits ([opened] vem do servidor, não do saldo); o que já
 * foi registrado só se corrige pela administração (Terceiro dia, Q1-06).
 */
export const openingTaken =
  (openings: Map<string, { opened: boolean; opening: number }>): Check =>
  (values) => {
    const taken = openings.get(values.productId);
    return taken?.opened
      ? {
          name: "productId",
          text:
            "O inventário inicial deste produto já foi registrado (" +
            kits(taken.opening) +
            "); a correção é com a administração.",
        }
      : null;
  };

/** Os saldos de kits que a correção do inventário inicial confere; `disputed` são os kits retidos por recontagem. */
type KitCounts = { opening: number; physical: number; reserved: number; disputed: number };

/** O mínimo do inventário inicial que as vendas já comprometem: a correção não fica abaixo dele (Dia na fábrica, R1-08). */
export const committedOpening = (b: KitCounts) => b.opening - (b.physical - b.reserved - b.disputed);

/** A correção do inventário inicial abaixo do que as vendas comprometem, pelo mínimo de cada produto. O servidor recusa o mesmo. */
export const coversSales =
  (committed: Map<string, number>): Check =>
  (values) => {
    const least = committed.get(values.productId) ?? 0;
    return Number(values.quantity) < least
      ? {
          name: "quantity",
          text: "As vendas já comprometem " + kits(least) + ": o saldo inicial correto é de no mínimo " + least + ".",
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
