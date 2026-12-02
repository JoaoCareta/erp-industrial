import React from "react";
import { displayInteger, integerFormat } from "../../shared/format/quantity";
import { orderNumber, piecesInLot } from "../domain/execution";
import type { Order } from "../domain/order";

const printTitles = ["Peça", "Por kit", "No lote", "Roteiro", "Assinatura"];

/** Roteiro impresso com coluna de assinatura por peça e a lista de peças da tela. */
export function OrderPieces({ order }: { order: Order }) {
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
          {order.pieces.map((piece, index) => (
            <tr key={index}>
              <th>{piece.name}</th>
              <td>{piece.perKit}</td>
              <td>{displayInteger(piecesInLot(piece.perKit, order.quantity))}</td>
              <td>{piece.steps.join(" → ")}</td>
              <td className="routing-signature" />
            </tr>
          ))}
        </tbody>
      </table>
      <section className="order-pieces" aria-label="Peças e roteiro">
        <h2>Peças e roteiro</h2>
        <ul>
          {order.pieces.map((piece, index) => (
            <li key={index}>
              <strong>{piece.name}</strong>
              <span>
                {integerFormat.format(piece.perKit)} por kit
                <small>{displayInteger(piecesInLot(piece.perKit, order.quantity))} no lote</small>
              </span>
              <ol aria-label={"Roteiro de " + piece.name}>
                {piece.steps.map((step, i) => (
                  <li key={i}>{step}</li>
                ))}
              </ol>
            </li>
          ))}
        </ul>
      </section>
    </>
  );
}
