import React from "react";
import { displayQuantity as display } from "@erp/shared/format/quantity";
import { DecimalForm } from "@erp/shared/ui/DecimalForm";
import { focusOnMount } from "@erp/shared/ui/forms";
import { movementTitles, type Movement, type Operation, type StockIntent } from "../domain/movements";

type Props = {
  pending: StockIntent | null;
  source: Movement | null;
  busy: boolean;
  canReceive: boolean;
  movementCount: number;
  unitCode: string;
  originLabels: Map<string, string>;
  formatDate: (instant: string) => string;
  send: (operation: Operation) => void;
  cancel: () => void;
  /** A recusa na tela tira a mensagem do lançamento anterior. */
  refused: () => void;
};

function ReceiptForms({
  movementCount,
  unitCode,
  send,
  refused,
}: Readonly<Pick<Props, "movementCount" | "unitCode" | "send" | "refused">>) {
  const receive = (kind: "opening" | "receipt") => (quantity: string) => send({ kind, quantity });
  const receipt = (
    <DecimalForm
      label="Quantidade de entrada"
      unit={unitCode}
      action="Registrar entrada"
      submit={receive("receipt")}
      refused={refused}
    />
  );
  if (movementCount > 0)
    return (
      <>
        <h2>Entrada de material</h2>
        {receipt}
      </>
    );
  return (
    <>
      <h2>Inventário inicial</h2>
      <DecimalForm
        label="Quantidade inicial"
        unit={unitCode}
        action="Registrar inventário"
        submit={receive("opening")}
        refused={refused}
      />
      <details>
        <summary>Começar por uma entrada</summary>
        {receipt}
      </details>
    </>
  );
}

/** Lançamento pendente para reenvio, confirmação de estorno ou novo inventário/entrada. */
export function StockEntry(props: Readonly<Props>) {
  const { pending, source, busy, unitCode, originLabels, formatDate, send, cancel } = props;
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
  if (source)
    return (
      <>
        <h2>Estornar {display(source.quantity, unitCode)}?</h2>
        <p>
          {movementTitles[source.kind]} · {formatDate(source.occurredAt)}
        </p>
        <div className="row">
          <button type="button" onClick={() => send({ kind: "reversal", sourceId: source.requestId })}>
            Confirmar estorno
          </button>
          <button type="button" ref={focusOnMount} onClick={cancel}>
            Cancelar
          </button>
        </div>
      </>
    );
  if (!props.canReceive) return <p>Novas entradas indisponíveis para este material.</p>;
  return <ReceiptForms key={props.movementCount} {...props} />;
}
