import { counted } from "@erp/shared/domain/plural";
import { formatDate } from "@erp/shared/format/dates";
import { kits } from "@erp/shared/format/quantity";
import type { EntryRefusal } from "@erp/shared/ui/EntryForm";

/** Os valores do formulário, como o `EntryForm` os lê. */
type Values = Record<string, string>;
/** Uma conferência antes de enviar: a recusa com o campo a marcar, ou nula. */
export type Check = (values: Values) => EntryRefusal | null;

/** A primeira recusa das [checks], na ordem dos campos. */
export const firstOf =
  (...checks: Check[]): Check =>
  (values) =>
    checks.reduce<EntryRefusal | null>((found, check) => found ?? check(values), null);

/**
 * A data ([field], do evento [what]) antes da data do evento de origem ([of], em [earliest]): "A data do estorno não pode
 * ser anterior à data da expedição (24/11/2026)." O servidor recusa o mesmo (Dia na fábrica, A1-37).
 */
export const notBefore =
  (field: string, what: string, earliest: string, of: string): Check =>
  (values) =>
    values[field] && values[field] < earliest
      ? {
          name: field,
          text: "A data " + what + " não pode ser anterior à data " + of + " (" + formatDate(earliest) + ").",
        }
      : null;

/** Mais kits em [field] do que [limit]: a recusa ([text]) diz quanto cabe e de onde vem o número. */
export const atMost =
  (field: string, limit: number, text: (limit: number) => string): Check =>
  (values) =>
    Number(values[field]) > limit ? { name: field, text: text(limit) } : null;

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
