import { pluralOf } from "@erp/shared/domain/plural";
import React from "react";
import { integerFormat } from "@erp/shared/format/quantity";
import { routes } from "@erp/shared/navigation/routes";
import { useAllowed, useNavigate } from "@erp/shared/session/PlantSession";
import { orderNumber, type Execution } from "../domain/execution";
import type { WorkTarget } from "../domain/kanban";

/** Cabeçalho da etapa: a peça (ou o produto, no roteiro do produto), a OS e o total no lote. */
export function WorkHeader({ work, target }: Readonly<{ work: Execution; target: WorkTarget }>) {
  const navigate = useNavigate();
  const canOpenOrder = useAllowed("orders.open", "production.read");
  const piece = work.pieces.find((p) => p.pieceIndex === target.pieceIndex);
  return (
    <div className="order-summary">
      <div>
        <h1>{piece?.name}</h1>
        <div className="order-subtitle">
          {canOpenOrder ? (
            <button
              type="button"
              className="work-order-link"
              aria-label="Abrir OS"
              onClick={() => navigate(routes.order(work.orderId))}
            >
              {orderNumber(work.number)} ›
            </button>
          ) : (
            <span>{orderNumber(work.number)}</span>
          )}
          <span>{work.productName}</span>
          <span>Ficha técnica v{work.version}</span>
        </div>
      </div>
      <div className="order-lot">
        <span className="order-label">{piece?.product ? "Kits no lote" : "Quantidade da peça no lote"}</span>
        <strong>
          {integerFormat.format(BigInt(piece?.total ?? 0))}{" "}
          {piece?.product
            ? pluralOf(Number(piece.total), "kit", "kits")
            : pluralOf(Number(piece?.total ?? 0), "peça", "peças")}
        </strong>
      </div>
    </div>
  );
}
