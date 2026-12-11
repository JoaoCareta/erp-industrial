import React, { useState } from "react";
import { refusalDetail } from "../api/http";
import { isRecord } from "../commands/intent";
import { useIdempotentCommand } from "../commands/useIdempotentCommand";
import { hasExtraPlaces, parseDecimal, TYPED_DECIMALS_REFUSAL } from "../domain/decimal";
import { usePlantSession } from "../session/PlantSession";
import { useAreaReport } from "./EntryArea";
import { EntryInput } from "./EntryInput";
import { moneyText } from "../format/money";
import { formText } from "./forms";
import { StatusLine } from "./StatusLine";

/**
 * Campo de formulário com a conversão central: `integer` vira número, `decimal` vira texto canônico
 * (o contrato usa texto para quantidades e valores) e os demais seguem como texto.
 */
export type EntryField = {
  name: string;
  label: string;
  /** `money`: reais com vírgula e até duas casas, enviado como decimal canônico. */
  kind?: "text" | "integer" | "decimal" | "money" | "date";
  min?: string;
  max?: string;
  options?: { value: string; label: string }[];
  maxLength?: number;
  defaultValue?: string;
  /** Decimal que pode ficar vazio: vazio segue como texto vazio. */
  optional?: boolean;
  /** Esvazia o campo quando um dos campos listados muda, como o preço negociado ao trocar o canal. */
  clearWhen?: string[];
  /** Valor sugerido quando um campo de `clearWhen` muda, no lugar de esvaziar. A pessoa pode alterá-lo em seguida. */
  fill?: (values: Record<string, string>) => string;
};
export type EntryValues = Record<string, string | number>;
type Raw = Record<string, string>;
/** `payload`: carga congelada no primeiro envio por `capture`; `draftKey`: rascunho que originou a entrada. */
type Intent = { id: string; values: Raw; payload?: Raw; draftKey?: string };

const decimalError = "Informe um número com até 12 dígitos inteiros e duas casas decimais.";
const isDecimal = (field: EntryField) => field.kind === "decimal" || field.kind === "money";
const decimalOf = (field: EntryField, text: string) => (field.optional && text === "" ? "" : parseDecimal(text));
/** O decimal abaixo do `min` do campo, como o valor total zero de uma compra. */
const belowMin = (field: EntryField, decimal: string) =>
  field.min !== undefined && decimal !== "" && Number(decimal) < Number(field.min);

/**
 * O primeiro decimal recusado, para marcar o campo, e o motivo: casas a mais, como o servidor diz (ADR 0016), fora do
 * formato ou abaixo do mínimo.
 */
function decimalRefusal(fields: EntryField[], raw: Raw): { name: string; text: string } | null {
  for (const field of fields.filter(isDecimal)) {
    const text = raw[field.name] ?? "";
    const decimal = decimalOf(field, text);
    if (decimal === null)
      return { name: field.name, text: hasExtraPlaces(text) ? TYPED_DECIMALS_REFUSAL : decimalError };
    if (belowMin(field, decimal))
      return { name: field.name, text: "Informe um valor a partir de " + moneyText(field.min ?? "") + "." };
  }
  return null;
}

/** Converte os textos do formulário. Devolve `null` quando um decimal é inválido. */
export function convertEntry(fields: EntryField[], raw: Raw): EntryValues | null {
  const values: EntryValues = {};
  for (const field of fields) {
    const text = raw[field.name] ?? "";
    if (field.kind === "integer") values[field.name] = Number(text);
    else if (isDecimal(field)) {
      const decimal = decimalOf(field, text);
      if (decimal === null || belowMin(field, decimal)) return null;
      values[field.name] = decimal;
    } else values[field.name] = text;
  }
  return values;
}

const isRaw = (value: unknown): value is Raw =>
  isRecord(value) && Object.values(value).every((v) => typeof v === "string");

/** Os campos conforme os valores, como uma operação que pede um campo a mais; na tela, os do envio pendente. */
type Fields = EntryField[] | ((values: Raw) => EntryField[]);
const fieldsAt = (fields: Fields, values: Raw) => (typeof fields === "function" ? fields(values) : fields);
const fieldsShown = (fields: Fields, pending: Intent | null | undefined, values: Raw) =>
  fieldsAt(fields, pending?.values ?? values);

function parser(fields: Fields) {
  return (raw: unknown): Intent | null =>
    isRecord(raw) &&
    typeof raw.id === "string" &&
    /^[a-f0-9-]{36}$/i.test(raw.id) &&
    isRaw(raw.values) &&
    fieldsAt(fields, raw.values).every((f) => typeof (raw.values as Raw)[f.name] === "string") &&
    (raw.payload === undefined || isRaw(raw.payload)) &&
    (raw.draftKey === undefined || typeof raw.draftKey === "string")
      ? (raw as Intent)
      : null;
}

function read(form: HTMLFormElement, fields: EntryField[]): Raw {
  const data = new FormData(form);
  return Object.fromEntries(fields.map((f) => [f.name, formText(data, f.name)]));
}

type Props = {
  /** Nome do comando na unidade, como `sales.dispatch`. A chave inclui a pessoa e a unidade. */
  command: string;
  label: string;
  fields: Fields;
  /** Texto de apoio. Num envio pendente, `submitted` é a carga guardada (a de `capture`, quando houver). */
  preview?: (values: Raw, submitted?: Raw) => string;
  /** Campo só de leitura, calculado dos valores, mostrado logo depois do campo `after`; não é enviado. */
  shown?: { after: string; label: string; value: (values: Raw) => string };
  /**
   * Congela dados derivados no primeiro envio, como o nome do canal e o preço de referência. Os reenvios
   * repetem essa carga mesmo que as opções mudem. `null` recusa a entrada sem enviar nada: a tela que recusa já mostra o
   * motivo junto dos campos (a perda com casas a mais, a falta de canal ativo), e o formulário não soma a recusa do servidor.
   */
  capture?: (values: Raw) => Raw | null;
  /**
   * Os valores que a tela já recusa junto dos campos (como na prévia): o botão fica desabilitado enquanto isso valer. O
   * reenvio de um comando pendente nunca fica barrado.
   */
  blocked?: (values: Raw) => boolean;
  /** Identifica o rascunho que preencheu o formulário: `onDraftConfirmed` só roda para um comando nascido dele. */
  draftKey?: string;
  onDraftConfirmed?: () => void;
  submit: (id: string, values: EntryValues) => Promise<unknown>;
  done: () => void;
};

/** O botão desabilitado enquanto grava e, fora de um reenvio, enquanto a tela recusa os valores ([Props.blocked]). */
function disabled({ blocked }: Props, values: Raw, command: { pending: Intent | null; busy: boolean }): boolean {
  return command.busy || (!command.pending && !!blocked?.(values));
}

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
    if (field.clearWhen?.includes(name) && input instanceof HTMLInputElement)
      input.value = field.fill?.(read(form, fields)) ?? "";
  }
}

const refused = "Operação recusada. ";
const refusedHint = "Confira os dados, o saldo e a permissão.";

/** Mantém os campos enviados e a identidade do comando entre recargas até o servidor confirmar. */
export function EntryForm(props: Readonly<Props>) {
  const { accountId, plant } = usePlantSession();
  return <EntryCommand {...props} storageKey={"erp.entry." + JSON.stringify([accountId, plant.id, props.command])} />;
}

/** Só formulários com campos viram cartão; um comando de botão único fica solto na seção. */
const formClass = (fields: unknown[]) => (fields.length > 0 ? "entry-form" : undefined);

export function EntryCommand(props: Readonly<Props & { storageKey: string }>) {
  const { storageKey, label, fields, preview, shown, submit, done } = props;
  const command = useIdempotentCommand<Intent>(storageKey, parser(fields));
  const { pending, busy } = command;
  const [message, show] = useState("");
  /** O campo decimal recusado antes de enviar, marcado até a próxima mudança. */
  const [invalid, setInvalid] = useState("");
  const refuse = ({ name, text }: { name: string; text: string }) => {
    setInvalid(name);
    setMessage(text);
  };
  const report = useAreaReport();
  /** A mensagem também vai para a área em volta, que a mantém quando a última ação tira o formulário da tela. */
  const setMessage = (text: string) => {
    show(text);
    report(text);
  };
  const [values, setValues] = useState<Raw>(pending?.values ?? {});
  const hint = preview?.(values, pending?.payload ?? pending?.values);
  const shownFields = fieldsShown(fields, pending, values);
  function confirmed(form: HTMLFormElement, intent: Intent) {
    form.reset();
    setValues({});
    if (props.draftKey !== undefined && intent.draftKey === props.draftKey) props.onDraftConfirmed?.();
    done();
    setMessage("Registro confirmado.");
  }
  async function send(form: HTMLFormElement) {
    const intent = pending ?? createIntent(props, read(form, shownFields));
    if (intent === null) return setMessage("");
    const base = intent.payload ?? intent.values;
    const refusal = decimalRefusal(fieldsAt(fields, base), base);
    if (refusal) return refuse(refusal);
    // Sem recusa, todo decimal converte: o `null` de convertEntry seria a mesma recusa.
    const converted = convertEntry(fieldsAt(fields, base), base);
    if (converted === null) return;
    // Só a mensagem da última ação: a recusa anterior some enquanto a nova tentativa grava.
    setMessage("");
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
      className={formClass(shownFields)}
      onChange={(e) => {
        clearDependents(e.currentTarget, shownFields, e.target);
        setValues(read(e.currentTarget, shownFields));
        setInvalid("");
        // Só a mensagem da última ação: mudar um campo começa outra, e a recusa anterior não fica ao lado da prévia nova.
        setMessage("");
      }}
      onSubmit={(e) => {
        e.preventDefault();
        void send(e.currentTarget);
      }}
    >
      {shownFields.length > 0 && (
        <fieldset disabled={!!pending || busy}>
          <legend>{label}</legend>
          {shownFields.map((f) => (
            <React.Fragment key={f.name}>
              <EntryInput
                field={f}
                stored={pending?.values[f.name]}
                storedLabel={pending?.payload?.[f.name]}
                invalid={invalid === f.name}
              />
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
      <button type="submit" disabled={disabled(props, values, command)}>
        {pending ? "Reenviar " + label.toLowerCase() : label}
      </button>
      {message && <StatusLine>{message}</StatusLine>}
    </form>
  );
}
