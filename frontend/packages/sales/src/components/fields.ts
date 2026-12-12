import type { EntryField } from "@erp/shared/ui/EntryForm";

/** Quantidade inteira de kits, de [min] até [max] quando há teto. */
export const count = (name: string, label: string, min = "0", max?: number): EntryField => ({
  name,
  label,
  kind: "integer",
  min,
  max: max?.toString(),
});
/** A data do evento, a partir da data de origem dele ([min]): a da venda, a da expedição ou a da inspeção. */
export const date = (label: string, min: string): EntryField => ({ name: "date", label, kind: "date", min });
export const reason = (label: string): EntryField => ({ name: "reason", label, maxLength: 500 });
