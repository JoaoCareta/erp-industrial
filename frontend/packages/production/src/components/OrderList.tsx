import React, { useRef, useState } from "react";
import { hasPendingCommand } from "@erp/shared/commands/useIdempotentCommand";
import { textLimits } from "@erp/shared/domain/textLimits";
import { formatDateTime } from "@erp/shared/format/dates";
import { integerFormat, kits } from "@erp/shared/format/quantity";
import { routes } from "@erp/shared/navigation/routes";
import { useDebounced, usePagedRead } from "@erp/shared/reads/usePagedRead";
import {
  useAllowed,
  useApi,
  useCommandKey,
  useNavigate,
  usePermission,
  usePreviousRoute,
  useTimeZone,
} from "@erp/shared/session/PlantSession";
import { DataTable, type TableColumn } from "@erp/shared/ui/DataTable";
import { Loading } from "@erp/shared/ui/Loading";
import { depart } from "@erp/shared/ui/motion";
import { Tabs, type Tab } from "@erp/shared/ui/Tabs";
import { productionPaths } from "../api";
import type { Correction } from "../domain/corrections";
import { orderNumber } from "../domain/execution";
import { keepListView, openingListView, type ListView } from "../domain/listView";
import { lotUnit, progressText, type Order, type OrderStatus } from "../domain/order";
import { ProductionError } from "./common";

const tabs: Tab<OrderStatus>[] = [
  { id: "released", label: "Abertas" },
  { id: "draft", label: "Rascunhos" },
  { id: "closed", label: "Encerradas" },
];
const noOrders: Record<OrderStatus, string> = {
  released: "Nenhuma OS aberta nesta unidade.",
  draft: "Nenhum rascunho de OS nesta unidade.",
  closed: "Nenhuma OS encerrada nesta unidade.",
};
const PANEL = "order-list-panel";
/** O maior texto de busca que o servidor aceita. */

const correctionColumns: TableColumn[] = [
  "OS",
  { label: "Produto", text: true },
  "Conferência",
  { label: "Motivo", text: true },
  { label: "Ação", text: true },
];

function OpenCorrections() {
  const navigate = useNavigate();
  const corrections = usePagedRead<Correction>(useApi(), productionPaths.corrections + "?state=pending");
  if (corrections.items === "error")
    return <ProductionError retry={corrections.reload} part="as divergências abertas" />;
  const open = corrections.items ?? [];
  if (!open.length) return null;
  return (
    <section>
      <h2>Divergências abertas na unidade</h2>
      <DataTable
        label="Divergências abertas na unidade"
        columns={correctionColumns}
        rows={open.map((c) => ({
          id: c.id,
          cells: [
            orderNumber(c.orderNumber),
            c.productName,
            integerFormat.format(c.prior) + " → " + kits(c.counted),
            c.reason,
            <button key="open" type="button" onClick={() => navigate(routes.order(c.orderId))}>
              Conferir divergência
            </button>,
          ],
        }))}
      />
      {corrections.nav}
    </section>
  );
}

function Orders({ orders }: Readonly<{ orders: Order[] }>) {
  const navigate = useNavigate();
  const timeZone = useTimeZone();
  const previous = usePreviousRoute();
  /** A linha de onde a pessoa saiu recebe o foco uma vez só: a busca que a traz de volta não tira o foco do campo. */
  const returning = useRef(previous?.page === "order" ? previous.orderId : null);
  const whole = orders.some((order) => !order.partial);
  const columns: TableColumn[] = [
    "OS",
    { label: "Produto", text: true },
    "Quantidade",
    ...(whole ? ["Andamento"] : []),
    "Criada em",
  ];
  const row = (order: Order) => (
    <button
      type="button"
      ref={(button) => {
        if (!button || returning.current !== order.id) return;
        returning.current = null;
        button.focus();
      }}
      aria-label={orderNumber(order.number) + " · " + order.productName}
      onClick={(e) => {
        depart(order.id, e.currentTarget);
        navigate(routes.order(order.id));
      }}
    >
      {orderNumber(order.number)}
    </button>
  );
  return (
    <DataTable
      label="Ordens da unidade"
      columns={columns}
      rows={orders.map((order) => ({
        id: order.id,
        cells: [
          row(order),
          order.productName,
          integerFormat.format(order.quantity) + " " + lotUnit(order),
          ...(whole ? [progressText(order)] : []),
          formatDateTime(order.createdAt, timeZone),
        ],
      }))}
    />
  );
}

/** A página da aba, a consulta em andamento, a falha com nova tentativa ou o vazio, que diz a aba e a busca. */
function OrderPage({ status, search, clear }: Readonly<ListView & { clear: () => void }>) {
  const { items, nav, reload } = usePagedRead<Order>(useApi(), productionPaths.list(status, search));
  if (items === "error") return <ProductionError retry={reload} part="as ordens" />;
  if (items === null) return <Loading>Carregando ordens…</Loading>;
  if (items.length === 0)
    return (
      <div className="order-empty">
        <p>{search ? "Nenhuma OS com “" + search + "” nesta aba." : noOrders[status]}</p>
        {search && (
          <button type="button" onClick={clear}>
            Limpar busca
          </button>
        )}
        {nav}
      </div>
    );
  return (
    <>
      <Orders orders={items} />
      {nav}
    </>
  );
}

export function OrderList() {
  const navigate = useNavigate();
  const canCreate = usePermission("production.create");
  const canReview = useAllowed("orders.correct.unit", "production.correct");
  const pending = hasPendingCommand(useCommandKey("production.create"));
  const [view, setView] = useState(openingListView(usePreviousRoute()?.page === "order"));
  const search = useDebounced(view.search.trim());
  const field = useRef<HTMLInputElement>(null);
  const show = (next: ListView) => {
    setView(next);
    keepListView(next);
  };
  return (
    <div className="order-index">
      <div className="page-actions order-title-row">
        <h1>Ordens de produção</h1>
        {canCreate && (
          <button className="order-action" type="button" onClick={() => navigate({ page: "newOrder" })}>
            {pending ? "Retomar criação da OS" : "Nova OS"}
          </button>
        )}
      </div>
      {canReview && <OpenCorrections />}
      <Tabs
        label="Situação das ordens"
        tabs={tabs}
        current={view.status}
        choose={(status) => show({ ...view, status })}
        panel={PANEL}
      />
      <div role="tabpanel" id={PANEL} aria-labelledby={PANEL + "-tab-" + view.status}>
        <label className="order-search">
          Buscar por OS ou produto{" "}
          <input
            ref={field}
            type="search"
            autoComplete="off"
            maxLength={textLimits.search}
            value={view.search}
            onChange={(e) => show({ ...view, search: e.target.value })}
          />
        </label>
        <OrderPage
          key={view.status}
          status={view.status}
          search={search}
          clear={() => {
            show({ ...view, search: "" });
            field.current?.focus();
          }}
        />
      </div>
    </div>
  );
}
