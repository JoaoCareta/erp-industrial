import React, { useState } from "react";
import { refusalDetail } from "../api/http";
import { isRecord } from "../commands/intent";
import { useIdempotentCommand } from "../commands/useIdempotentCommand";
import { parseDecimal } from "../domain/decimal";
import { usePlantSession } from "../session/PlantSession";

/**
 * Campo de formulário com a conversão central: `integer` vira número, `decimal` vira texto canônico
 * (o contrato usa texto para quantidades e valores) e os demais seguem como texto.
 */
export type EntryField = {
  name: string;
  label: string;
  kind?: "text" | "integer" | "decimal" | "date";
  min?: string;
  max?: string;
  options?: { value: string; label: string }[];
  maxLength?: number;
  defaultValue?: string;
};
export type EntryValues = Record<string, string | number>;
type Raw = Record<string, string>;
type Intent = { id: string; values: Raw };

const decimalError = "Informe um número com até 12 dígitos inteiros e seis casas decimais.";

/** Converte os textos do formulário. Devolve `null` quando um decimal é inválido. */
export function convertEntry(fields: EntryField[], raw: Raw): EntryValues | null {
  const values: EntryValues = {};
  for (const field of fields) {
    const text = raw[field.name] ?? "";
    if (field.kind === "integer") values[field.name] = Number(text);
    else if (field.kind === "decimal") {
      const decimal = parseDecimal(text);
      if (decimal === null) return null;
      values[field.name] = decimal;
    } else values[field.name] = text;
  }
  return values;
}

function parser(fields: EntryField[]) {
  return (raw: unknown): Intent | null =>
    isRecord(raw) &&
    typeof raw.id === "string" &&
    /^[a-f0-9-]{36}$/i.test(raw.id) &&
    isRecord(raw.values) &&
    fields.every((f) => typeof (raw.values as Raw)[f.name] === "string")
      ? (raw as Intent)
      : null;
}

function read(form: HTMLFormElement, fields: EntryField[]): Raw {
  const data = new FormData(form);
  return Object.fromEntries(fields.map((f) => [f.name, String(data.get(f.name) ?? "")]));
}

type Props = {
  /** Nome do comando na unidade, como `sales.dispatch`. A chave inclui a pessoa e a unidade. */
  command: string;
  label: string;
  fields: EntryField[];
  preview?: (values: Raw) => string;
  submit: (id: string, values: EntryValues) => Promise<unknown>;
  done: () => void;
};

/** Mantém os campos enviados e a identidade do comando entre recargas até o servidor confirmar. */
export function EntryForm(props: Props) {
  const { accountId, plant } = usePlantSession();
  return <EntryCommand {...props} storageKey={"erp.entry." + JSON.stringify([accountId, plant.id, props.command])} />;
}

export function EntryCommand({ storageKey, label, fields, preview, submit, done }: Props & { storageKey: string }) {
  const command = useIdempotentCommand<Intent>(storageKey, parser(fields));
  const { pending, busy } = command;
  const [message, setMessage] = useState("");
  const [values, setValues] = useState<Raw>(pending?.values ?? {});
  async function send(form: HTMLFormElement) {
    const intent = pending ?? { id: crypto.randomUUID(), values: read(form, fields) };
    const converted = convertEntry(fields, intent.values);
    if (converted === null) return setMessage(decimalError);
    const outcome = await command.submit(intent, (i) => submit(i.id, converted));
    if (outcome.status === "confirmed") {
      form.reset();
      setValues({});
      done();
      setMessage("Registro confirmado.");
    } else if (outcome.status === "refused") {
      setMessage("Operação recusada. " + refusalDetail(outcome.error, "Confira os dados, o saldo e a permissão."));
      done();
    } else if (outcome.status === "unconfirmed")
      setMessage("Resultado pendente. Reenvie para consultar a mesma operação.");
  }
  return (
    <form
      onChange={(e) => setValues(read(e.currentTarget, fields))}
      onSubmit={(e) => {
        e.preventDefault();
        void send(e.currentTarget);
      }}
    >
      {fields.length > 0 && (
        <fieldset disabled={!!pending || busy}>
          <legend>{label}</legend>
          {fields.map((f) => (
            <EntryInput key={f.name} field={f} stored={pending?.values[f.name]} />
          ))}
        </fieldset>
      )}
      {preview && <output>{preview(values)}</output>}
      <button type="submit" disabled={busy}>
        {pending ? "Reenviar " + label.toLowerCase() : label}
      </button>
      {message && <p role="status">{message}</p>}
    </form>
  );
}

function EntryInput({ field, stored }: { field: EntryField; stored?: string }) {
  if (field.options)
    return (
      <label>
        {field.label}
        <select aria-label={field.label} required name={field.name} defaultValue={stored ?? ""}>
          <option value="">Selecione</option>
          {field.options.map((o) => (
            <option key={o.value} value={o.value}>
              {o.label}
            </option>
          ))}
        </select>
      </label>
    );
  const type = field.kind === "integer" ? "number" : field.kind === "decimal" ? "text" : (field.kind ?? "text");
  return (
    <label>
      {field.label}
      <input
        required
        name={field.name}
        type={type}
        inputMode={field.kind === "decimal" ? "decimal" : undefined}
        step={field.kind === "integer" ? "1" : undefined}
        min={field.min}
        max={field.max}
        maxLength={field.maxLength}
        defaultValue={stored ?? field.defaultValue ?? ""}
      />
    </label>
  );
}
