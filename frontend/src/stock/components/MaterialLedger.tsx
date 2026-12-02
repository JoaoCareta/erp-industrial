import React from "react";
import { displayQuantity as display } from "../../shared/format/quantity";
import { canReverse, movementTitles, type Movement } from "../domain/movements";

type Props = {
  movements: Movement[];
  unitCode: string;
  originLabels: Map<string, string>;
  formatDate: (instant: string) => string;
  /** Ausente quando a pessoa não pode lançar; desabilitado com lançamento pendente. */
  reverse?: { disabled: boolean; choose: (movement: Movement) => void };
};

/** Extrato de movimentos com a origem de cada estorno e a OS de cada entrada de produção interna. */
export function MaterialLedger({ movements, unitCode, originLabels, formatDate, reverse }: Props) {
  if (!movements.length) return <p>Sem movimentos para este material.</p>;
  const reversed = new Set(movements.map((m) => m.sourceId));
  return (
    <div className="stock-ledger">
      <table>
        <caption>Extrato de movimentos</caption>
        <thead>
          <tr>
            <th>Data e hora</th>
            <th>Movimento</th>
            <th>Quantidade</th>
            {reverse && <th>Ação</th>}
          </tr>
        </thead>
        <tbody>
          {movements.map((m) => (
            <tr key={m.requestId} id={"movement-" + m.requestId}>
              <td>
                <time dateTime={m.occurredAt}>{formatDate(m.occurredAt)}</time>
              </td>
              <td>
                {movementTitles[m.kind]}
                {m.sourceId && (
                  <small>
                    <a href={"#movement-" + m.sourceId}>Origem: {originLabels.get(m.sourceId)}</a>
                  </small>
                )}
                {m.kind === "internal" && (
                  <small>
                    OS {m.orderId} · Conferência {m.receiptId}
                    {m.actorName && <> · {m.actorName}</>}
                  </small>
                )}
              </td>
              <td>{display(m.quantity, unitCode)}</td>
              {reverse && (
                <td>
                  {canReverse(m, reversed) && (
                    <button type="button" disabled={reverse.disabled} onClick={() => reverse.choose(m)}>
                      Estornar
                    </button>
                  )}
                </td>
              )}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
