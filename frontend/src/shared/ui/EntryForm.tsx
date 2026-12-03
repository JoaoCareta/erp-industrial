import React, { useState } from "react";
import { refusalDetail } from "../api/http";
import { isRecord } from "../commands/intent";
import { useIdempotentCommand } from "../commands/useIdempotentCommand";
import { parseDecimal } from "../domain/decimal";
import { todayIn } from "../format/dates";
import { usePlantSession, useTimeZone } from "../session/PlantSession";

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
  /** Esvazia o campo quando um dos campos listados muda, como o preço negociado ao trocar o canal. */
  clearWhen?: string[];
};
export type EntryValues = Record<string, string | number>;
type Raw = Record<string, string>;
/** `payload`: carga congelada no primeiro envio por `capture`; `draftKey`: rascunho que originou a entrada. */
type Intent = { id: string; values: Raw; payload?: Raw; draftKey?: string };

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

const isRaw = (value: unknown): value is Raw =>
  isRecord(value) && Object.values(value).every((v) => typeof v === "string");

function parser(fields: EntryField[]) {
  return (raw: unknown): Intent | null =>
    isRecord(raw) &&
    typeof raw.id === "string" &&
    /^[a-f0-9-]{36}$/i.test(raw.id) &&
    isRaw(raw.values) &&
    fields.every((f) => typeof (raw.values as Raw)[f.name] === "string") &&
    (raw.payload === undefined || isRaw(raw.payload)) &&
    (raw.draftKey === undefined || typeof raw.draftKey === "string")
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
  /** Texto de apoio. Num envio pendente, `submitted` é a carga guardada (a de `capture`, quando houver). */
  preview?: (values: Raw, submitted?: Raw) => string;
  /** Campo só de leitura, calculado dos valores, mostrado logo depois do campo `after`; não é enviado. */
  shown?: { after: string; label: string; value: (values: Raw) => string };
  /**
   * Congela dados derivados no primeiro envio, como o nome do canal e o preço de referência. Os reenvios
   * repetem essa carga mesmo que as opções mudem. `null` recusa a entrada.
   */
  capture?: (values: Raw) => Raw | null;
  /** Identifica o rascunho que preencheu o formulário: `onDraftConfirmed` só roda para um comando nascido dele. */
  draftKey?: string;
  onDraftConfirmed?: () => void;
  submit: (id: string, values: EntryValues) => Promise<unknown>;
  done: () => void;
};

function createIntent({ capture, draftKey }: Props, values: Raw): Intent | null {
  if (!capture) return { id: crypto.randomUUID(), values, draftKey };
  const payload = capture(values);
  return payload && { id: crypto.randomUUID(), values, payload, draftKey };
}

function clearDependents(form: HTMLFormElement, fields: EntryField[], changed: EventTarget) {
  const name = changed instanceof Element ? changed.getAttribute("name") : null;
  if (name === null) return;
  for (const field of fields) {
    const input = form.elements.namedItem(field.name);
    if (field.clearWhen?.includes(name) && input instanceof HTMLInputElement) input.value = "";
  }
}

const FIRST_DAY = "2000-01-01";
const refused = "Operação recusada. ";
const refusedHint = "Confira os dados, o saldo e a permissão.";

/** Mantém os campos enviados e a identidade do comando entre recargas até o servidor confirmar. */
export function EntryForm(props: Props) {
  const { accountId, plant } = usePlantSession();
  return <EntryCommand {...props} storageKey={"erp.entry." + JSON.stringify([accountId, plant.id, props.command])} />;
}

/** Só formulários com campos viram cartão; um comando de botão único fica solto na seção. */
const formClass = (fields: unknown[]) => (fields.length > 0 ? "entry-form" : undefined);

export function EntryCommand(props: Props & { storageKey: string }) {
  const { storageKey, label, fields, preview, shown, submit, done } = props;
  const command = useIdempotentCommand<Intent>(storageKey, parser(fields));
  const { pending, busy } = command;
  const [message, setMessage] = useState("");
  const [values, setValues] = useState<Raw>(pending?.values ?? {});
  const hint = preview?.(values, pending?.payload ?? pending?.values);
  function confirmed(form: HTMLFormElement, intent: Intent) {
    form.reset();
    setValues({});
    if (props.draftKey !== undefined && intent.draftKey === props.draftKey) props.onDraftConfirmed?.();
    done();
    setMessage("Registro confirmado.");
  }
  async function send(form: HTMLFormElement) {
    const intent = pending ?? createIntent(props, read(form, fields));
    if (intent === null) return setMessage(refused + refusedHint);
    const base = intent.payload ?? intent.values;
    const converted = convertEntry(fields, base);
    if (converted === null) return setMessage(decimalError);
    const outcome = await command.submit(intent, (i) => submit(i.id, { ...base, ...converted }));
    if (outcome.status === "confirmed") confirmed(form, intent);
    else if (outcome.status === "refused") {
      setMessage(refused + refusalDetail(outcome.error, refusedHint));
      done();
    } else if (outcome.status === "unconfirmed")
      setMessage("Resultado pendente. Reenvie para consultar a mesma operação.");
  }
  return (
    <form
      className={formClass(fields)}
      onChange={(e) => {
        clearDependents(e.currentTarget, fields, e.target);
        setValues(read(e.currentTarget, fields));
      }}
      onSubmit={(e) => {
        e.preventDefault();
        void send(e.currentTarget);
      }}
    >
      {fields.length > 0 && (
        <fieldset disabled={!!pending || busy}>
          <legend>{label}</legend>
          {fields.map((f) => (
            <React.Fragment key={f.name}>
              <EntryInput field={f} stored={pending?.values[f.name]} storedLabel={pending?.payload?.[f.name]} />
              {shown?.after === f.name && (
                <label>
                  {shown.label}
                  <input readOnly tabIndex={-1} value={shown.value(pending?.values ?? values) || "—"} />
                </label>
              )}
            </React.Fragment>
          ))}
        </fieldset>
      )}
      {hint && <output>{hint}</output>}
      <button type="submit" disabled={busy}>
        {pending ? "Reenviar " + label.toLowerCase() : label}
      </button>
      {message && <p role="status">{message}</p>}
    </form>
  );
}

type InputProps = { field: EntryField; stored?: string; storedLabel?: string };

/** Um envio pendente com valor que saiu das opções (canal desabilitado) continua visível e reenviável. */
function EntrySelect({
  field,
  stored,
  storedLabel,
  options,
}: InputProps & { options: { value: string; label: string }[] }) {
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

function EntryInput({ field, stored, storedLabel }: InputProps) {
  const bounds = useBounds(field);
  if (field.options)
    return <EntrySelect field={field} stored={stored} storedLabel={storedLabel} options={field.options} />;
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
        min={bounds.min}
        max={bounds.max}
        maxLength={field.maxLength}
        defaultValue={stored ?? field.defaultValue ?? ""}
      />
    </label>
  );
}
