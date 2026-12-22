import React, { useState } from "react";
import { integerFormat } from "@erp/shared/format/quantity";
import { arrive } from "@erp/shared/ui/motion";
import { goTo } from "@erp/shared/ui/goTo";
import { orderNumber } from "../domain/execution";
import { lotUnit, statusLabels, type Order } from "../domain/order";
import { BackToOrders } from "./common";

/** A OS encerrada agora, nesta tela, recebe o carimbo; a que já abre encerrada, não. */
function useStamp(status: Order["status"]) {
  const [seen, setSeen] = useState({ status, stamped: false });
  if (seen.status !== status) setSeen({ status, stamped: status === "closed" });
  return seen.stamped;
}

/** O produto, a situação e o lote da OS; ao abrir, o foco vai ao título. */
export function OrderSummary({ order }: Readonly<{ order: Order }>) {
  const stamped = useStamp(order.status);
  return (
    <div className="order-summary" data-stamped={stamped || undefined}>
      <div>
        <div className="order-heading">
          <h1 ref={goTo} tabIndex={-1}>
            {order.productName}
          </h1>
          <span className="order-badge" aria-live="polite" data-status={order.status}>
            {statusLabels[order.status]}
          </span>
        </div>
        <div className="order-subtitle">
          <strong className="order-number" ref={(number) => arrive(order.id, number)}>
            {orderNumber(order.number)}
          </strong>
          <span>{order.productCode}</span>
          <span>Ficha técnica V{order.version}</span>
        </div>
      </div>
      <div className="order-lot">
        <span className="order-label">Lote de produção</span>
        <strong>
          {integerFormat.format(order.quantity)} {lotUnit(order)}
        </strong>
      </div>
    </div>
  );
}

/** Voltar e as ações da OS inteira numa linha só; [closing] nulo: a pessoa não encerra esta OS agora. */
export function OrderActions({ closing, close }: Readonly<{ closing: boolean | null; close: () => void }>) {
  return (
    <div className="page-actions order-actions">
      <BackToOrders />
      <button type="button" onClick={() => window.print()}>
        Imprimir OS
      </button>
      {closing !== null && (
        <button type="button" aria-expanded={closing} onClick={close}>
          Encerrar OS
        </button>
      )}
    </div>
  );
}
