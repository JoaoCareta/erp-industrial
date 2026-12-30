import { textLimits } from "@erp/shared/domain/textLimits";
import { todayIn } from "@erp/shared/format/dates";
import { useTimeZone } from "@erp/shared/session/PlantSession";
import type { EntryField } from "@erp/shared/ui/EntryForm";

/** Quantidade inteira de kits, de [min] até [max] quando há teto. */
export const count = (name: string, label: string, min = "0", max?: number): EntryField => ({
  name,
  label,
  kind: "integer",
  min,
  max: max?.toString(),
});
/**
 * A data do evento: começa em hoje, no calendário da fábrica, como a da venda, e aceita desde a data de origem dele ([min]),
 * a da venda, a da expedição ou a da inspeção.
 */
export function useDateField() {
  const today = todayIn(useTimeZone());
  return (label: string, min: string): EntryField => ({ name: "date", label, kind: "date", min, defaultValue: today });
}
export const reason = (label: string): EntryField => ({ name: "reason", label, maxLength: textLimits.note });
