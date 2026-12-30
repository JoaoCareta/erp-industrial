import React, { useState } from "react";
import { refusalDetail, unansweredText } from "../api/http";
import { ENTRY_PREFIX, useIdempotentCommand } from "../commands/useIdempotentCommand";
import { usePlantSession } from "../session/PlantSession";
import { useAreaReport, useLastAction } from "./EntryArea";
import { EntryInput } from "./EntryInput";
import { fieldsAt, parser, withValues, type Fields, type Intent } from "./entryIntent";
import { entryRefusals, focusRefused } from "./entryRefusals";
import {
  convertEntry,
  decimalRefusal,
  sentence,
  textRefusal,
  type EntryField,
  type EntryRefusal,
  type EntryValues,
  type Raw,
} from "./entryValues";
import { formText, resetForm } from "./forms";
import { StatusLine } from "./StatusLine";
import { useKeptFocus } from "./useKeptFocus";

export type { EntryField, EntryRefusal, EntryValues } from "./entryValues";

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
  /**
   * Campo só de leitura, calculado dos valores (num envio pendente, os da carga guardada), mostrado logo antes do campo `before`
   * ou depois do campo `after`; não é enviado.
   */
  shown?: { before?: string; after?: string; label: string; value: (values: Raw) => string };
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
  /**
   * A recusa que a tela já sabe dar antes de enviar, com o número que falta (o disponível, o que cabe na remessa, a data
   * mínima): o campo [EntryRefusal.name] fica marcado, o motivo aparece e nada é enviado.
   */
  check?: (values: Raw) => EntryRefusal | null;
  /** A confirmação do registro, como "Remessa registrada."; sem ela, "Registro confirmado.". */
  confirmation?: string;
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

/** O envio que ficou sem resposta oferece o reenvio; enquanto grava, o botão continua com o próprio nome. */
const buttonText = (label: string, { pending, busy }: { pending: Intent | null; busy: boolean }) =>
  pending && !busy ? "Reenviar " + label.toLowerCase() : label;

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
  return <EntryCommand {...props} storageKey={ENTRY_PREFIX + JSON.stringify([accountId, plant.id, props.command])} />;
}

/** Só formulários com campos viram cartão; um comando de botão único fica solto na seção. */
const formClass = (fields: unknown[]) => (fields.length > 0 ? "entry-form" : undefined);

type CalculatedProps = Pick<Props, "shown"> & {
  side: "before" | "after";
  field: string;
  values: Raw;
  pending: Intent | null;
};

/** O campo só de leitura ([Props.shown]) no lado pedido do campo [field]. */
function Calculated({ shown, side, field, values, pending }: Readonly<CalculatedProps>) {
  if (shown?.[side] !== field) return null;
  return (
    <label>
      {shown.label}
      <input readOnly tabIndex={-1} value={shown.value(pending?.payload ?? values) || "—"} />
    </label>
  );
}

export function EntryCommand(props: Readonly<Props & { storageKey: string }>) {
  const { storageKey, label, fields, preview, shown, submit, done } = props;
  const command = useIdempotentCommand<Intent>(storageKey, parser(fields));
  const { busy } = command;
  const pending = withValues(fields, command.pending);
  const button = useKeptFocus(busy);
  const [message, setMessage] = useState<{ text: string; tone?: "refused" | "confirmed" }>({ text: "" });
  /** As recusas de antes do envio, cada uma sob o seu campo, até o valor servir. */
  const [refusals, setRefusals] = useState<EntryRefusal[]>([]);
  const refusalOf = (name: string) => refusals.find((r) => r.name === name)?.text;
  const report = useAreaReport();
  const action = useLastAction();
  /** A mensagem também vai para a área em volta, que a mantém quando a última ação tira o formulário da tela. */
  const announce = (text: string, tone?: "refused" | "confirmed") => {
    setMessage({ text, tone });
    report(text);
    action.claim(text);
  };
  const [values, setValues] = useState<Raw>(pending?.values ?? {});
  /** Os valores na tela: os do envio pendente ou os que estão sendo digitados. */
  const current = pending?.values ?? values;
  const hint = preview?.(current, pending?.payload ?? pending?.values);
  const shownFields = fieldsAt(fields, current);
  const calculated = { shown, pending, values: current };
  function confirmed(form: HTMLFormElement, intent: Intent) {
    const kept = shownFields.filter((f) => f.kept).map((f) => [f.name, intent.values[f.name]]);
    const values: Raw = Object.fromEntries(kept);
    resetForm(
      form,
      shownFields.map((f) => ({ name: f.name, defaultValue: values[f.name] ?? f.defaultValue })),
    );
    setRefusals([]);
    setValues(values);
    if (props.draftKey !== undefined && intent.draftKey === props.draftKey) props.onDraftConfirmed?.();
    done();
    announce(props.confirmation ?? "Registro confirmado.", "confirmed");
  }
  /** A recusa que a tela dá antes de enviar: o decimal, o texto e a conferência do formulário ([Props.check]). */
  const screenRefusal = (base: Raw) =>
    decimalRefusal(fieldsAt(fields, base), base) ?? textRefusal(fieldsAt(fields, base), base) ?? props.check?.(base);
  /**
   * O navegador barra o envio (campo vazio, `min`, `max`, formato) antes do `onSubmit`, só com a bolha do primeiro campo
   * inválido. No lugar dela, cada campo recusado mostra o porquê, todos de uma vez, e o foco vai ao primeiro.
   */
  const explain = (e: React.SyntheticEvent<HTMLInputElement | HTMLSelectElement>) => {
    const { form, name } = e.currentTarget;
    if (!form) return;
    const found = entryRefusals(form, shownFields, read(form, shownFields), props.check);
    if (!found.some((r) => r.name === name)) return;
    e.preventDefault();
    announce("");
    setRefusals(found);
    focusRefused(form, found);
  };
  async function send(form: HTMLFormElement) {
    const intent = pending ?? createIntent(props, read(form, shownFields));
    if (intent === null) return announce("");
    const base = intent.payload ?? intent.values;
    const refusal = screenRefusal(base);
    if (refusal) {
      const found = entryRefusals(form, shownFields, base, props.check);
      // O campo que saiu da tela (um envio guardado) não tem onde mostrar o motivo: ele fica no pé do formulário.
      if (!found.length) return announce(refusal.text, "refused");
      setRefusals(found);
      return focusRefused(form, found);
    }
    // Sem recusa, todo decimal converte: o `null` de convertEntry seria a mesma recusa.
    const converted = convertEntry(fieldsAt(fields, base), base);
    if (converted === null) return;
    // Só a mensagem da última ação: a recusa anterior some enquanto a nova tentativa grava.
    announce("");
    const outcome = await command.submit(intent, (i) => submit(i.id, { ...base, ...converted }));
    if (outcome.status === "confirmed") confirmed(form, intent);
    else if (outcome.status === "refused") {
      announce(refused + sentence(refusalDetail(outcome.error, refusedHint)), "refused");
      done();
    } else if (outcome.status === "unconfirmed")
      announce(unansweredText(outcome.error, "Resultado pendente. Reenvie para consultar a mesma operação."));
  }
  return (
    <form
      className={formClass(shownFields)}
      onChange={(e) => {
        clearDependents(e.currentTarget, shownFields, e.target);
        const next = read(e.currentTarget, shownFields);
        setValues(next);
        if (refusals.length) {
          const left = entryRefusals(e.currentTarget, shownFields, next, props.check);
          setRefusals(left.filter((r) => refusalOf(r.name) !== undefined));
        }
        // Só a mensagem da última ação: mudar um campo começa outra, e a recusa anterior não fica ao lado da prévia nova.
        announce("");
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
              <Calculated {...calculated} side="before" field={f.name} />
              <EntryInput
                field={f}
                stored={pending?.values[f.name]}
                storedLabel={pending?.payload?.[f.name]}
                refusal={refusalOf(f.name)}
                onInvalid={explain}
              />
              <Calculated {...calculated} side="after" field={f.name} />
            </React.Fragment>
          ))}
        </fieldset>
      )}
      {hint && <output>{hint}</output>}
      <button
        ref={button}
        type="submit"
        disabled={disabled(props, values, command)}
        aria-busy={busy}
        data-done={message.tone === "confirmed"}
      >
        {buttonText(label, command)}
      </button>
      <StatusLine refusal={message.tone === "refused"}>{action.visible(message.text)}</StatusLine>
    </form>
  );
}
