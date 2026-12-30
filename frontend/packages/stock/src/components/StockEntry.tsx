import React, { useState } from "react";
import { displayQuantity as display } from "@erp/shared/format/quantity";
import { DecimalForm } from "./DecimalForm";
import { movementTitles, type Operation, type StockIntent } from "../domain/movements";

type Props = {
  pending: StockIntent | null;
  busy: boolean;
  canReceive: boolean;
  /** O material já teve lançamento: o inventário inicial não cabe mais. */
  opened: boolean;
  unitCode: string;
  originLabels: Map<string, string>;
  send: (operation: Operation) => void;
  /** A recusa na tela tira a mensagem do lançamento anterior. */
  refused: () => void;
};

function ReceiptForms({
  opened,
  unitCode,
  send,
  refused,
}: Readonly<Pick<Props, "opened" | "unitCode" | "send" | "refused">>) {
  // O material sem movimento começa pelo inventário inicial ou, por escolha, direto por uma entrada: um formulário por vez.
  const [receiving, setReceiving] = useState(opened);
  const common = { unit: unitCode, refused };
  if (receiving)
    return (
      <>
        <h2>Entrada de material</h2>
        <DecimalForm
          key="receipt"
          label="Quantidade de entrada"
          action="Registrar entrada"
          submit={(quantity) => send({ kind: "receipt", quantity })}
          {...common}
        />
      </>
    );
  return (
    <>
      <h2>Inventário inicial</h2>
      <DecimalForm
        key="opening"
        label="Quantidade inicial"
        action="Registrar inventário"
        submit={(quantity) => send({ kind: "opening", quantity })}
        {...common}
      />
      <button type="button" onClick={() => setReceiving(true)}>
        Começar por uma entrada
      </button>
    </>
  );
}

/** Lançamento pendente para reenvio ou novo inventário ou entrada. */
export function StockEntry(props: Readonly<Props>) {
  const { pending, busy, unitCode, originLabels, send } = props;
  if (pending)
    return (
      <>
        <h2>{movementTitles[pending.kind]}</h2>
        <p>{pending.kind === "reversal" ? originLabels.get(pending.sourceId) : display(pending.quantity, unitCode)}</p>
        <button type="button" disabled={busy} onClick={() => send(pending)}>
          {busy ? "Enviando…" : "Reenviar lançamento"}
        </button>
      </>
    );
  if (!props.canReceive) return <p>Novas entradas indisponíveis para este material.</p>;
  return <ReceiptForms key={String(props.opened)} {...props} />;
}
