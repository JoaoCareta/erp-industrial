import React from "react";
import { displayInteger, integerFormat } from "@erp/shared/format/quantity";
import { stageName } from "@erp/shared/navigation/routes";
import { keyed } from "@erp/shared/ui/keyed";
import { orderNumber, piecesInLot } from "../domain/execution";
import { perUnit, type Order } from "../domain/order";
import { BundleSeparation } from "./BundleSeparation";

/**
 * Roteiro impresso com coluna de assinatura por peça e a lista de peças da tela. O roteiro do produto vem depois das
 * peças, com o nome do produto e um por unidade (na OS de intermediário, por unidade do intermediário). Na OS do kit de
 * produtos (ADR 0028), os produtos do kit, sem roteiro, ficam no lugar das peças.
 */
export function OrderPieces({ order }: Readonly<{ order: Order }>) {
  const productSteps = order.productSteps ?? [];
  const bundled = (order.bundleLines ?? []).map((line) => ({ name: line.name, perKit: line.perBundle, steps: [] }));
  const lines = bundled.length ? "Produtos" : "Peças";
  const route = [
    ...bundled,
    ...order.pieces,
    ...(productSteps.length ? [{ name: order.productName, perKit: 1, steps: productSteps }] : []),
  ].map((piece) => ({ ...piece, steps: piece.steps.map((step) => step.name) }));
  const pieces = keyed(route, (piece) => piece.name);
  const unit = perUnit(order);
  const printTitles = [bundled.length ? "Produto" : "Peça", "Por " + unit, "No lote", "Roteiro", "Assinatura"];
  return (
    <>
      <table className="print-routing">
        <thead>
          <tr>
            <th colSpan={5}>
              {orderNumber(order.number)} · {order.productName} · Ficha técnica V{order.version}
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
              <td>{piece.steps.join(" → ")}</td>
              <td className="routing-signature" />
            </tr>
          ))}
        </tbody>
      </table>
      <section className="order-pieces" aria-label={lines + " e roteiro"}>
        <h2>{lines} e roteiro</h2>
        <BundleSeparation order={order} />
        <ul>
          {pieces.map(({ key, item: piece }) => (
            <li key={key}>
              <strong>{piece.name}</strong>
              <span>
                {integerFormat.format(piece.perKit) + " por " + unit}
                <small>{displayInteger(piecesInLot(piece.perKit, order.quantity))} no lote</small>
              </span>
              <ol aria-label={"Roteiro de " + piece.name}>
                {keyed(piece.steps, (step) => step).map(({ key: stepKey, item: step }) => (
                  <li key={stepKey}>{stageName(step)}</li>
                ))}
              </ol>
            </li>
          ))}
        </ul>
      </section>
    </>
  );
}
