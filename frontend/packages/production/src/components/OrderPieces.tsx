import React from "react";
import { displayInteger, integerFormat } from "@erp/shared/format/quantity";
import { keyed } from "@erp/shared/ui/keyed";
import { orderNumber, piecesInLot } from "../domain/execution";
import type { Order } from "../domain/order";

const printTitles = ["Peça", "Por kit", "No lote", "Roteiro", "Assinatura"];

/** Roteiro impresso com coluna de assinatura por peça e a lista de peças da tela. */
export function OrderPieces({ order }: Readonly<{ order: Order }>) {
  const pieces = keyed(order.pieces, (piece) => piece.name);
  return (
    <>
      <table className="print-routing">
        <thead>
          <tr>
            <th colSpan={5}>
              {orderNumber(order.number)} · {order.productName} · Ficha técnica v{order.version}
            </th>
          </tr>
          <tr>
            {printTitles.map((title) => (
              <th key={title}>{title}</th>
            ))}
          </tr>
        </thead>
        <tbody>
          {pieces.map(({ key, item: piece }) => (
            <tr key={key}>
              <th>{piece.name}</th>
              <td>{piece.perKit}</td>
              <td>{displayInteger(piecesInLot(piece.perKit, order.quantity))}</td>
              <td>{piece.steps.map((step) => step.name).join(" → ")}</td>
              <td className="routing-signature" />
            </tr>
          ))}
        </tbody>
      </table>
      <section className="order-pieces" aria-label="Peças e roteiro">
        <h2>Peças e roteiro</h2>
        <ul>
          {pieces.map(({ key, item: piece }) => (
            <li key={key}>
              <strong>{piece.name}</strong>
              <span>
                {integerFormat.format(piece.perKit)} por kit
                <small>{displayInteger(piecesInLot(piece.perKit, order.quantity))} no lote</small>
              </span>
              <ol aria-label={"Roteiro de " + piece.name}>
                {keyed(piece.steps, (step) => step.name).map(({ key: stepKey, item: step }) => (
                  <li key={stepKey}>{step.name}</li>
                ))}
              </ol>
            </li>
          ))}
        </ul>
      </section>
    </>
  );
}
