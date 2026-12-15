import React, { useId } from "react";
import { todayIn } from "../format/dates";
import { moneyText } from "../format/money";
import { useTimeZone } from "../session/PlantSession";
import { AmountInput } from "./AmountInput";
import type { EntryField } from "./EntryForm";

const FIRST_DAY = "2000-01-01";

type InputProps = {
  field: EntryField;
  stored?: string;
  storedLabel?: string;
  invalid?: boolean;
  /** O navegador recusou o campo (vazio, `min`, `max` ou formato) antes do envio. */
  onInvalid?: React.FormEventHandler<HTMLInputElement | HTMLSelectElement>;
};

/** Um envio pendente com valor que saiu das opções (canal desabilitado) continua visível e reenviável. */
function EntrySelect({
  field,
  stored,
  storedLabel,
  options,
  invalid,
  onInvalid,
}: Readonly<InputProps & { options: { value: string; label: string }[] }>) {
  const missing = stored !== undefined && stored !== "" && !options.some((o) => o.value === stored);
  return (
    <label>
      {field.label}
      <select
        aria-label={field.label}
        aria-invalid={invalid}
        required
        name={field.name}
        onInvalid={onInvalid}
        defaultValue={stored ?? field.defaultValue ?? ""}
      >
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

/** Inteiro usa o teclado numérico; os demais seguem o tipo do campo. */
const inputType = (kind: EntryField["kind"]) => (kind === "integer" ? "number" : (kind ?? "text"));

export function EntryInput({ field, stored, storedLabel, invalid = false, onInvalid }: Readonly<InputProps>) {
  const bounds = useBounds(field);
  const suggestions = useId();
  if (field.options)
    return (
      <EntrySelect
        field={field}
        stored={stored}
        storedLabel={storedLabel}
        options={field.options}
        invalid={invalid}
        onInvalid={onInvalid}
      />
    );
  // Dinheiro e quantidade cortam a 3ª casa enquanto se digita (ADR 0016).
  if (field.kind === "money" || field.kind === "decimal")
    return (
      <label>
        {field.label}
        <AmountInput
          required={!field.optional}
          name={field.name}
          aria-invalid={invalid}
          onInvalid={onInvalid}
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
        list={field.suggestions && suggestions}
        step={field.kind === "integer" ? "1" : undefined}
        min={bounds.min}
        max={bounds.max}
        aria-invalid={invalid}
        onInvalid={onInvalid}
        defaultValue={stored ?? field.defaultValue ?? ""}
      />
      {field.suggestions && (
        <datalist id={suggestions}>
          {field.suggestions.map((text) => (
            <option key={text} value={text} />
          ))}
        </datalist>
      )}
    </label>
  );
}
