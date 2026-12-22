import { kits } from "@erp/shared/format/quantity";
import React, { useId, useState } from "react";
import { focusOnMount, quiet } from "@erp/shared/ui/forms";
import type { ReceiptIntent } from "../domain/intents";
import { FieldError, refusedField } from "./common";

type Props = {
  max: number;
  /** A OS com o roteiro do produto: a conferência também aponta as perdidas depois dele, e as conferidas aceitam 0 (A1). */
  lossAllowed: boolean;
  batch: ReceiptIntent | null;
  busy: boolean;
  editing: boolean;
  setEditing: (editing: boolean) => void;
  amount: string;
  setAmount: (amount: string) => void;
  lost: string;
  setLost: (lost: string) => void;
  receive: () => void;
};

/** Negativo, fracionado ou abaixo de [min]: o campo pede um inteiro de [min] em diante. */
const notWhole = (amount: string, min: number) => Number(amount) < min || !Number.isInteger(Number(amount));

/**
 * A frase da tela para o que não vai ao servidor (terceiro dia, Q2-05; A1): conferidas e perdidas juntas passam do "Por
 * conferir", um campo não é inteiro, ou as duas somam zero. Nulo quando o envio cabe.
 */
function refusal(amount: string, lost: string, max: number, lossAllowed: boolean): string | null {
  const min = lossAllowed ? 0 : 1;
  const total = Number(amount) + Number(lost);
  if (total > max) return "A conferência cabe até " + kits(max) + ": é o que está em «Por conferir».";
  if (notWhole(amount, min) || notWhole(lost, 0))
    return "Informe um número inteiro de " + min + " a " + kits(max) + ".";
  if (total < 1) return "Informe ao menos 1 unidade, conferida ou perdida.";
  return null;
}

type FieldProps = {
  label: string;
  min: number;
  max: number;
  value: string | number;
  batch: boolean;
  /** O motivo da recusa e o id do texto dele, o mesmo para os dois campos: a conta é a soma. */
  why: string | undefined;
  errorId: string;
  change: (value: string) => void;
  focus?: boolean;
};

function Field({ label, min, max, value, batch, why, errorId, change, focus = false }: Readonly<FieldProps>) {
  return (
    <label>
      {label}{" "}
      <input
        ref={focus ? focusOnMount : undefined}
        type="number"
        min={min}
        max={max}
        step="1"
        value={value}
        disabled={batch}
        {...refusedField(errorId, why)}
        onInvalid={quiet(!!why)}
        onChange={(e) => change(e.target.value)}
      />
    </label>
  );
}

/** A frase do envio como está; nula com a conferência pendente, que reenvia os números dela. */
function submitRefusal({ batch, amount, lost, max, lossAllowed }: Readonly<Props>): string | null {
  if (batch) return null;
  return refusal(amount, lossAllowed ? lost : "0", max, lossAllowed);
}

/**
 * A frase do envio digitado (terceiro dia, Q2-05): a frase é da tela, e o navegador não abre a bolha dele. Sem nada digitado,
 * nula até a tentativa de envio; com a perda, as conferidas em branco valem 0 (validação do A1).
 */
function typedRefusal(props: Readonly<Props>): string | null {
  const untouched = props.amount === "" && (!props.lossAllowed || props.lost === "0");
  return untouched ? null : submitRefusal(props);
}

/** As conferidas e, na OS com o roteiro do produto, as perdidas depois dele (A1); o pendente mostra os números dele. */
function Fields({ props, why }: Readonly<{ props: Readonly<Props>; why: string | undefined }>) {
  const errorId = useId();
  const { max, lossAllowed, batch, amount, lost } = props;
  const shared = { max, batch: !!batch, why, errorId };
  return (
    <div className="entry-field">
      <div className="order-form">
        <Field
          label="Unidades conferidas"
          min={lossAllowed ? 0 : 1}
          value={batch?.quantity ?? amount}
          change={props.setAmount}
          focus
          {...shared}
        />
        {lossAllowed && (
          <Field label="Unidades perdidas" min={0} value={batch?.lost ?? lost} change={props.setLost} {...shared} />
        )}
      </div>
      <FieldError id={errorId} text={why} />
    </div>
  );
}

/** A conferência de unidades: as conferidas e, na OS com o roteiro do produto, as perdidas depois dele (A1). */
export function FinishedReceiptForm(props: Readonly<Props>) {
  const { batch, busy, editing, setEditing, receive } = props;
  const [tried, setTried] = useState(false);
  const why = typedRefusal(props) ?? (tried ? submitRefusal(props) : null);
  if (!editing && !batch)
    return (
      <button className="order-action" onClick={() => setEditing(true)}>
        Conferir produtos
      </button>
    );
  return (
    <form
      className="order-confirm"
      onSubmit={(e) => {
        e.preventDefault();
        if (submitRefusal(props) === null) receive();
        else setTried(true);
      }}
    >
      <Fields props={props} why={why ?? undefined} />
      <div className="row">
        <button type="submit" disabled={busy} aria-busy={busy}>
          {batch ? "Reenviar conferência" : "Confirmar entrada"}
        </button>
        {!batch && (
          <button type="button" onClick={() => setEditing(false)}>
            Cancelar
          </button>
        )}
      </div>
    </form>
  );
}
