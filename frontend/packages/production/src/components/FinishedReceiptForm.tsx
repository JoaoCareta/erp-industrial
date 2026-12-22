import { kits } from "@erp/shared/format/quantity";
import React from "react";
import { focusOnMount, quiet } from "@erp/shared/ui/forms";
import type { ReceiptIntent } from "../domain/intents";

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
  refused: boolean;
  change: (value: string) => void;
  focus?: boolean;
};

function Field({ label, min, max, value, batch, refused, change, focus = false }: Readonly<FieldProps>) {
  return (
    <label>
      {label}{" "}
      <input
        ref={focus ? focusOnMount : undefined}
        required
        type="number"
        min={min}
        max={max}
        step="1"
        value={value}
        disabled={batch}
        aria-invalid={refused || undefined}
        onInvalid={quiet(refused)}
        onChange={(e) => change(e.target.value)}
      />
    </label>
  );
}

/**
 * A frase do envio digitado (terceiro dia, Q2-05): a frase é da tela, e o navegador não abre a bolha dele. Sem nada digitado ou
 * com a conferência pendente, nula.
 */
function typedRefusal({ batch, amount, lost, max, lossAllowed }: Readonly<Props>): string | null {
  if (batch || amount === "") return null;
  return refusal(amount, lossAllowed ? lost : "0", max, lossAllowed);
}

/** As conferidas e, na OS com o roteiro do produto, as perdidas depois dele (A1); o pendente mostra os números dele. */
function Fields({ props, refused }: Readonly<{ props: Readonly<Props>; refused: boolean }>) {
  const { max, lossAllowed, batch, amount, lost } = props;
  const shared = { max, batch: !!batch, refused };
  return (
    <>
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
    </>
  );
}

/** A conferência de unidades: as conferidas e, na OS com o roteiro do produto, as perdidas depois dele (A1). */
export function FinishedReceiptForm(props: Readonly<Props>) {
  const { batch, busy, editing, setEditing, receive } = props;
  const why = typedRefusal(props);
  if (!editing && !batch)
    return (
      <button className="order-action" onClick={() => setEditing(true)}>
        Conferir produtos
      </button>
    );
  return (
    <form
      className="order-confirm order-form"
      onSubmit={(e) => {
        e.preventDefault();
        if (why === null) receive();
      }}
    >
      <Fields props={props} refused={why !== null} />
      {why && <p role="alert">{why}</p>}
      <button type="submit" disabled={busy}>
        {batch ? "Reenviar conferência" : "Confirmar entrada"}
      </button>
      {!batch && (
        <button type="button" onClick={() => setEditing(false)}>
          Cancelar
        </button>
      )}
    </form>
  );
}
