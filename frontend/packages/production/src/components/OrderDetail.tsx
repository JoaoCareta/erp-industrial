import React, { useState } from "react";
import { IntermediateCost } from "@erp/costs";
import { integerFormat } from "@erp/shared/format/quantity";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useAllowed, usePermission } from "@erp/shared/session/PlantSession";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import { productionPaths } from "../api";
import { orderNumber, type Execution } from "../domain/execution";
import { lotUnit, statusLabels, type ClosureRow, type ConsumptionSummary, type Order } from "../domain/order";
import { ClosureReview, closureRows } from "./ClosureReview";
import { BackToOrders, Unopened } from "./common";
import { ConsumptionBadge } from "./ConsumptionBadge";
import { FinishedKitReceipt } from "./FinishedKitReceipt";
import { IntermediateReceipt } from "./IntermediateReceipt";
import { KitRecount } from "./KitRecount";
import { OrderConsumption, ORDER_PANEL, OrderTabs, type OrderTab } from "./OrderConsumption";
import { OrderMaterials } from "./OrderMaterials";
import { OrderPieces } from "./OrderPieces";
import { OrderRelease } from "./OrderRelease";
import { StageHistory } from "./StageHistory";

function Summary({ order }: Readonly<{ order: Order }>) {
  return (
    <div className="order-summary">
      <div>
        <div className="order-heading">
          <h1>{order.productName}</h1>
          <span className="order-badge" aria-live="polite" data-status={order.status}>
            {statusLabels[order.status]}
          </span>
        </div>
        <div className="order-subtitle">
          <strong className="order-number">{orderNumber(order.number)}</strong>
          <span>{order.productCode}</span>
          <span>Ficha técnica v{order.version}</span>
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

type Loaded = {
  order: Order;
  progress: { value: Execution | "error" | null; reload: () => void; refresh: () => void };
  update: (order: Order) => void;
  reload: () => void;
};

/** A conferência do encerramento, quando o consumo e as reservas da OS já chegaram (Economia). */
type Sections = { closure: ClosureRow[] | null };

type Revisions = { lines: number; refreshLines: () => void; refreshReceipts: () => void; receipts: number };

/** Custeio do intermediário e encerramento. Sem leitura de custos, a OS de intermediário não é encerrada aqui. */
function CostAndClosure({
  order,
  reload,
  lines,
  closure,
}: Pick<Loaded, "order" | "reload"> & Sections & { lines: number }) {
  const canClose = usePermission("production.close");
  const costsGranted = useAllowed("orders.data.costs", "costs.read");
  const canCost = order.canSeeInternalCosts ?? costsGranted;
  const output = order.output;
  return (
    <>
      {output && canCost && (
        <IntermediateCost
          key={order.status}
          orderId={order.id}
          unitCode={output.unitCode}
          canEstimate={canClose && order.status !== "closed"}
          revision={lines}
        />
      )}
      <EntryArea open={canClose && order.status === "released" && (!output || canCost) && !!closure}>
        {closure && (
          <ClosureReview
            key={closure.map((row) => row.materialId + row.leftover).join()}
            order={order}
            defaults={closure}
            done={reload}
          />
        )}
      </EntryArea>
    </>
  );
}

/** Recontagem e conferência de kits, ou conferência do intermediário produzido. */
function Receipts({ order, revisions: r }: Readonly<{ order: Order; revisions: Revisions }>) {
  const canReceive = usePermission("production.receive") && order.status === "released";
  const canCorrect = useAllowed("orders.correct.unit", "production.correct");
  if (order.status === "draft") return null;
  if (order.output)
    return (
      <IntermediateReceipt orderId={order.id} output={order.output} canReceive={canReceive} refresh={r.refreshLines} />
    );
  return (
    <>
      {canCorrect && <KitRecount key={"recount-" + r.lines} orderId={order.id} refresh={r.refreshReceipts} />}
      <FinishedKitReceipt
        key={"receipts-" + r.receipts}
        orderId={order.id}
        closed={order.status === "closed"}
        canReceive={canReceive}
        onReceived={r.refreshLines}
      />
    </>
  );
}

function ExecutionSections({ order, reload, closure }: Readonly<Pick<Loaded, "order" | "reload"> & Sections>) {
  const [lines, setLines] = useState(0);
  const [receipts, setReceipts] = useState(0);
  const revisions = {
    lines,
    receipts,
    refreshLines: () => setLines((n) => n + 1),
    refreshReceipts: () => setReceipts((n) => n + 1),
  };
  return (
    <>
      <CostAndClosure order={order} reload={reload} lines={lines} closure={closure} />
      <Receipts order={order} revisions={revisions} />
    </>
  );
}

/**
 * Os apontamentos de todas as etapas da OS liberada, com o estorno para quem corrige a OS e o aviso de que ele valeu; na OS
 * encerrada ([closed]), sem estorno.
 */
function OrderReports({
  progress,
  reversed,
  closed,
}: Readonly<{ progress: Execution | "error" | null; reversed: () => void; closed: boolean }>) {
  const [notice, setNotice] = useState("");
  if (!progress || progress === "error") return null;
  const done = () => {
    setNotice("Apontamento estornado.");
    reversed();
  };
  return <StageHistory work={progress} reversed={done} notice={notice} started={() => setNotice("")} locked={closed} />;
}

function LoadedOrder({ order, progress, update, reload }: Readonly<Loaded>) {
  const started = !!progress.value && progress.value !== "error" && progress.value.reports.length > 0;
  const tracked = !order.partial && order.status !== "draft";
  const consumption = useRead<ConsumptionSummary>(useApi(), tracked ? productionPaths.consumption(order.id) : null);
  const [tab, setTab] = useState<OrderTab>("order");
  const summary = consumption.value;
  const panel = tracked ? { role: "tabpanel", id: ORDER_PANEL + "-order", "aria-labelledby": "order-tab-order" } : {};
  const closed = () => {
    reload();
    consumption.refresh();
  };
  /** O estorno devolve peças e consumo: o andamento e a aba Consumo releem. */
  const reversed = () => {
    progress.refresh();
    consumption.refresh();
  };
  return (
    <div className="order-detail">
      <BackToOrders />
      <button type="button" onClick={() => window.print()}>
        Imprimir OS
      </button>
      <Summary order={order} />
      {summary && summary !== "error" && <ConsumptionBadge summary={summary} open={() => setTab("consumption")} />}
      {tracked && <OrderTabs tab={tab} choose={setTab} />}
      {tracked && (
        <div
          role="tabpanel"
          id={ORDER_PANEL + "-consumption"}
          aria-labelledby="order-tab-consumption"
          hidden={tab !== "consumption"}
        >
          <OrderConsumption summary={summary} retry={consumption.reload} />
        </div>
      )}
      <div className="order-columns" {...panel} hidden={tab !== "order"}>
        <OrderRelease key={"stage-" + order.status} order={order} started={started} update={update} />
        {!order.partial && (
          <>
            <OrderMaterials key={"materials-" + order.status} order={order} progress={progress} summary={summary} />
            <ExecutionSections order={order} reload={closed} closure={closureRows(summary, progress.value)} />
          </>
        )}
        <OrderPieces order={order} />
        <OrderReports progress={progress.value} reversed={reversed} closed={order.status === "closed"} />
      </div>
    </div>
  );
}

/** Ordem de produção: liberação, materiais, conferência, custeio do intermediário, encerramento e roteiro. */
export function OrderDetail({ orderId }: Readonly<{ orderId: string }>) {
  const api = useApi();
  const result = useRead<Order>(api, productionPaths.order(orderId));
  const opened = result.value && result.value !== "error" && result.value.status !== "draft";
  const progress = useRead<Execution>(api, opened ? productionPaths.execution(orderId) : null);
  const order = result.value;
  if (!order || order === "error")
    return (
      <>
        <BackToOrders />
        <Unopened order={order} refusal={result.refusal} retry={result.reload} />
      </>
    );
  return <LoadedOrder order={order} progress={progress} update={result.setValue} reload={result.refresh} />;
}
