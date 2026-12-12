import React, { type ReactNode } from "react";
import { hasPendingCommand } from "@erp/shared/commands/useIdempotentCommand";
import { integerFormat, kits } from "@erp/shared/format/quantity";
import { routes } from "@erp/shared/navigation/routes";
import { usePagedRead } from "@erp/shared/reads/usePagedRead";
import { useAllowed, useApi, useCommandKey, useNavigate, usePermission } from "@erp/shared/session/PlantSession";
import { productionPaths } from "../api";
import { orderNumber } from "../domain/execution";
import type { Correction } from "../domain/corrections";
import { lotUnit, statusLabels, type Order } from "../domain/order";
import { ProductionError } from "./common";
import { StatusLine } from "@erp/shared/ui/StatusLine";

function OpenCorrections() {
  const api = useApi();
  const navigate = useNavigate();
  const corrections = usePagedRead<Correction>(api, productionPaths.corrections + "?state=pending");
  if (corrections.items === "error") return <ProductionError retry={corrections.reload} />;
  const open = corrections.items ?? [];
  if (!open.length) return null;
  return (
    <section>
      <h2>Divergências abertas na unidade</h2>
      <ul>
        {open.map((c) => (
          <li key={c.id}>
            {[orderNumber(c.orderNumber), c.productName, c.prior + " → " + kits(c.counted), c.reason].join(" · ")}{" "}
            <button onClick={() => navigate(routes.order(c.orderId))}>Conferir divergência</button>
          </li>
        ))}
      </ul>
      {corrections.nav}
    </section>
  );
}

function Orders({ orders }: Readonly<{ orders: Order[] }>) {
  const navigate = useNavigate();
  if (!orders.length) return <p className="order-empty">Nenhuma ordem de produção nesta unidade.</p>;
  return (
    <ul className="order-list" aria-label="Ordens da unidade">
      {orders.map((order) => (
        <li key={order.id}>
          <button type="button" onClick={() => navigate(routes.order(order.id))}>
            <span className="order-number">{orderNumber(order.number)}</span>
            <strong>{order.productName}</strong>
            <span>
              {integerFormat.format(order.quantity)} {lotUnit(order)}
            </span>
            <span className="order-badge" data-status={order.status}>
              {statusLabels[order.status]}
            </span>
          </button>
        </li>
      ))}
    </ul>
  );
}

/** A lista da página atual, a consulta em andamento ou a falha com nova tentativa. */
function OrderPage({
  items,
  nav,
  reload,
}: Readonly<{ items: Order[] | "error" | null; nav: ReactNode; reload: () => void }>) {
  if (items === "error") return <ProductionError retry={reload} />;
  if (items === null) return <StatusLine>Carregando ordens…</StatusLine>;
  return (
    <>
      <Orders orders={items} />
      {nav}
    </>
  );
}

export function OrderList() {
  const api = useApi();
  const navigate = useNavigate();
  const canCreate = usePermission("production.create");
  const canReview = useAllowed("orders.correct.unit", "production.correct");
  const pending = hasPendingCommand(useCommandKey("production.create"));
  const list = usePagedRead<Order>(api, productionPaths.orders);
  return (
    <div className="order-index">
      <div className="order-title-row">
        <h1>Ordens de produção</h1>
        {canCreate && (
          <button className="order-action" type="button" onClick={() => navigate({ page: "newOrder" })}>
            {pending ? "Retomar criação da OS" : "Nova OS"}
          </button>
        )}
      </div>
      {canReview && <OpenCorrections />}
      <OrderPage items={list.items} nav={list.nav} reload={list.reload} />
    </div>
  );
}
