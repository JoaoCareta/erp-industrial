import { isRecord } from "../commands/intent";
import type { EntryField, Raw } from "./entryValues";

/** `payload`: carga congelada no primeiro envio por `capture`; `draftKey`: rascunho que originou a entrada. */
export type Intent = { id: string; values: Raw; payload?: Raw; draftKey?: string };

const isRaw = (value: unknown): value is Raw =>
  isRecord(value) && Object.values(value).every((v) => typeof v === "string");

/** Os campos conforme os valores, como uma operação que pede um campo a mais; na tela, os do envio pendente. */
export type Fields = EntryField[] | ((values: Raw) => EntryField[]);
export const fieldsAt = (fields: Fields, values: Raw) => (typeof fields === "function" ? fields(values) : fields);
export const fieldsShown = (fields: Fields, pending: Intent | null | undefined, values: Raw) =>
  fieldsAt(fields, pending?.values ?? values);

/** Os valores guardados com o campo que a tela passou a pedir depois do envio ([EntryField.whenMissing]). */
const completed = (fields: Fields, values: Raw): Raw => ({
  ...Object.fromEntries(fieldsAt(fields, values).flatMap((f) => (f.whenMissing ? [[f.name, f.whenMissing]] : []))),
  ...values,
});
export const withValues = (fields: Fields, intent: Intent): Intent => ({
  ...intent,
  values: completed(fields, intent.values),
});

export function parser(fields: Fields) {
  return (raw: unknown): Intent | null =>
    isRecord(raw) &&
    typeof raw.id === "string" &&
    /^[a-f0-9-]{36}$/i.test(raw.id) &&
    isRaw(raw.values) &&
    fieldsAt(fields, raw.values).every((f) => typeof completed(fields, raw.values as Raw)[f.name] === "string") &&
    (raw.payload === undefined || isRaw(raw.payload)) &&
    (raw.draftKey === undefined || typeof raw.draftKey === "string")
      ? withValues(fields, raw as Intent)
      : null;
}
