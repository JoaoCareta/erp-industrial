import React, { useId, type ReactNode } from "react";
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
  /** Por que o valor não serve; aparece logo abaixo do campo. */
  refusal?: string;
  /** O navegador recusou o campo (vazio, `min`, `max` ou formato) antes do envio. */
  onInvalid?: React.ReactEventHandler<HTMLInputElement | HTMLSelectElement>;
};

/** O que o leitor de tela precisa para ligar o campo à mensagem dele. */
type Marks = { "aria-invalid": boolean; "aria-describedby"?: string };

/** O campo com o motivo da recusa logo abaixo, fora do rótulo para não entrar no nome dele. */
function Field({ refusal, children }: Readonly<{ refusal?: string; children: (marks: Marks) => ReactNode }>) {
  const id = useId();
  return (
    <span className="entry-field">
      {children({ "aria-invalid": refusal !== undefined, "aria-describedby": refusal && id })}
      {refusal && (
        <span id={id} className="field-error">
          {refusal}
        </span>
      )}
    </span>
  );
}

/** Um envio pendente com valor que saiu das opções (canal desabilitado) continua visível e reenviável. */
function EntrySelect({
  field,
  stored,
  storedLabel,
  options,
  marks,
  onInvalid,
}: Readonly<InputProps & { marks: Marks; options: { value: string; label: string }[] }>) {
  const missing = stored !== undefined && stored !== "" && !options.some((o) => o.value === stored);
  return (
    <label>
      {field.label}
      <select
        aria-label={field.label}
        {...marks}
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

export function EntryInput(props: Readonly<InputProps>) {
  return <Field refusal={props.refusal}>{(marks) => <EntryControl {...props} marks={marks} />}</Field>;
}

function EntryControl({ field, stored, storedLabel, marks, onInvalid }: Readonly<InputProps & { marks: Marks }>) {
  const bounds = useBounds(field);
  const suggestions = useId();
  if (field.options)
    return (
      <EntrySelect
        field={field}
        stored={stored}
        storedLabel={storedLabel}
        options={field.options}
        marks={marks}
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
          {...marks}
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
        {...marks}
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
