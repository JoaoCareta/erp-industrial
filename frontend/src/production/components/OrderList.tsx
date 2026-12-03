import React from "react";
import { hasPendingCommand } from "../../shared/commands/useIdempotentCommand";
import { integerFormat } from "../../shared/format/quantity";
import { routes } from "../../shared/navigation/routes";
import { usePagedRead } from "../../shared/reads/usePagedRead";
import { useRead } from "../../shared/reads/useRead";
import { useApi, useCommandKey, useNavigate, usePermission } from "../../shared/session/PlantSession";
import { productionPaths } from "../api";
import { orderNumber } from "../domain/execution";
import { lotUnit, statusLabels, type Correction, type Order } from "../domain/order";
import { ProductionError } from "./common";

function OpenCorrections() {
  const api = useApi();
  const navigate = useNavigate();
  const corrections = useRead<Correction[]>(api, productionPaths.corrections);
  if (corrections.value === "error") return <ProductionError retry={corrections.reload} />;
  const open = corrections.value?.filter((c) => c.state === "pending") ?? [];
  if (!open.length) return null;
  return (
    <section>
      <h2>Divergências abertas na unidade</h2>
      <ul>
        {open.map((c) => (
          <li key={c.id}>
            {c.reason}
            <button onClick={() => navigate(routes.order(c.orderId))}>Conferir divergência</button>
          </li>
        ))}
      </ul>
    </section>
  );
}

function Orders({ orders }: { orders: Order[] }) {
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

export function OrderList() {
  const api = useApi();
  const navigate = useNavigate();
  const canCreate = usePermission("production.create");
  const canReview = usePermission("production.correct");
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
      {list.items === "error" ? (
        <ProductionError retry={list.reload} />
      ) : list.items === null ? (
        <p role="status">Carregando ordens…</p>
      ) : (
        <>
          <Orders orders={list.items} />
          {list.nav}
        </>
      )}
    </div>
  );
}
