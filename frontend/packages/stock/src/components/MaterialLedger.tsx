import React from "react";
import { orderNumber } from "@erp/shared/format/order";
import { displayQuantity as display } from "@erp/shared/format/quantity";
import { canReverse, movementTitles, type Movement } from "../domain/movements";

type Props = {
  movements: Movement[];
  unitCode: string;
  originLabels: Map<string, string>;
  formatDate: (instant: string) => string;
  /** Ausente quando a pessoa não pode lançar; desabilitado com lançamento pendente. */
  reverse?: { disabled: boolean; choose: (movement: Movement) => void };
};

/**
 * Extrato de movimentos com a origem de cada estorno e a OS pelo número na baixa, na devolução e na produção interna, que
 * diz também quem conferiu (Dia na fábrica, A1-29 e A1-45).
 */
export function MaterialLedger({ movements, unitCode, originLabels, formatDate, reverse }: Readonly<Props>) {
  if (!movements.length) return <p>Sem movimentos para este material.</p>;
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
                {m.orderNumber != null && <> · {orderNumber(m.orderNumber)}</>}
                {m.kind === "internal" && m.actorName && <> · {m.actorName}</>}
                {m.sourceId && (
                  <small>
                    <a href={"#movement-" + m.sourceId}>Origem: {originLabels.get(m.sourceId)}</a>
                  </small>
                )}
              </td>
              <td>{display(m.quantity, unitCode)}</td>
              {reverse && (
                <td>
                  {canReverse(m) && (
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
