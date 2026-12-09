import React from "react";
import { todayIn } from "../format/dates";
import { moneyText } from "../format/money";
import { useTimeZone } from "../session/PlantSession";
import { AmountInput } from "./AmountInput";
import type { EntryField } from "./EntryForm";

const FIRST_DAY = "2000-01-01";

type InputProps = { field: EntryField; stored?: string; storedLabel?: string };

/** Um envio pendente com valor que saiu das opções (canal desabilitado) continua visível e reenviável. */
function EntrySelect({
  field,
  stored,
  storedLabel,
  options,
}: Readonly<InputProps & { options: { value: string; label: string }[] }>) {
  const missing = stored !== undefined && stored !== "" && !options.some((o) => o.value === stored);
  return (
    <label>
      {field.label}
      <select aria-label={field.label} required name={field.name} defaultValue={stored ?? field.defaultValue ?? ""}>
        <option value="">Selecione</option>
        {missing && <option value={stored}>{storedLabel ?? stored}</option>}
        {options.map((o) => (
          <option key={o.value} value={o.value}>
            {o.label}
          </option>
        ))}
      </select>
    </label>
  );
}

/** Datas de lançamento seguem a faixa do servidor: de 2000 até hoje no fuso da fábrica. */
function useBounds(field: EntryField): { min?: string; max?: string } {
  const today = todayIn(useTimeZone());
  if (field.kind !== "date") return { min: field.min, max: field.max };
  return { min: field.min ?? FIRST_DAY, max: field.max ?? today };
}

/** Inteiro usa o teclado numérico; decimal fica em texto para aceitar vírgula. */
function inputType(kind: EntryField["kind"]): string {
  if (kind === "integer") return "number";
  if (kind === "decimal") return "text";
  return kind ?? "text";
}

export function EntryInput({ field, stored, storedLabel }: Readonly<InputProps>) {
  const bounds = useBounds(field);
  if (field.options)
    return <EntrySelect field={field} stored={stored} storedLabel={storedLabel} options={field.options} />;
  if (field.kind === "money")
    return (
      <label>
        {field.label}
        <AmountInput
          required={!field.optional}
          name={field.name}
          defaultValue={moneyText(stored ?? field.defaultValue ?? "")}
        />
      </label>
    );
  const type = inputType(field.kind);
  return (
    <label>
      {field.label}
      <input
        required={!field.optional}
        name={field.name}
        type={type}
        inputMode={field.kind === "decimal" ? "decimal" : undefined}
        step={field.kind === "integer" ? "1" : undefined}
        min={bounds.min}
        max={bounds.max}
        maxLength={field.maxLength}
        defaultValue={stored ?? field.defaultValue ?? ""}
      />
    </label>
  );
}
