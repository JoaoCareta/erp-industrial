import React, { useState } from "react";
import { IntermediateCost } from "../../costs";
import { integerFormat } from "../../shared/format/quantity";
import { useRead } from "../../shared/reads/useRead";
import { useApi, useAllowed, usePermission } from "../../shared/session/PlantSession";
import { EntryForm, type EntryField } from "../../shared/ui/EntryForm";
import { closeOrder, productionPaths } from "../api";
import { orderNumber, type Execution } from "../domain/execution";
import { lotUnit, statusLabels, type Order } from "../domain/order";
import { BackToOrders, ProductionError } from "./common";
import { FinishedKitReceipt } from "./FinishedKitReceipt";
import { IntermediateReceipt } from "./IntermediateReceipt";
import { KitRecount } from "./KitRecount";
import { OrderMaterials } from "./OrderMaterials";
import { OrderPieces } from "./OrderPieces";
import { OrderRelease } from "./OrderRelease";
import { StatusLine } from "../../shared/ui/StatusLine";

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

function Closure({ order, done }: Readonly<{ order: Order; done: () => void }>) {
  const api = useApi();
  const fields: EntryField[] = [{ name: "reason", label: "Motivo do encerramento", maxLength: 500 }];
  if (order.output) fields.push({ name: "totalCost", label: "Custo total apurado (R$)", kind: "money" });
  return (
    <section className="no-print">
      <details>
        <summary>Encerrar OS</summary>
        <p>Confira as unidades recebidas e a reserva restante de cada material antes de encerrar.</p>
        <EntryForm
          command={"production.close:" + order.id}
          label="Confirmar encerramento"
          fields={fields}
          submit={(_, body) => closeOrder(api, order.id, body)}
          done={done}
        />
      </details>
    </section>
  );
}

type Loaded = {
  order: Order;
  progress: { value: Execution | "error" | null; reload: () => void };
  update: (order: Order) => void;
  reload: () => void;
};

type Revisions = { lines: number; refreshLines: () => void; refreshReceipts: () => void; receipts: number };

/** Custeio do intermediário e encerramento. Sem leitura de custos, a OS de intermediário não é encerrada aqui. */
function CostAndClosure({ order, reload, lines }: Pick<Loaded, "order" | "reload"> & { lines: number }) {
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
      {canClose && order.status === "released" && (!output || canCost) && <Closure order={order} done={reload} />}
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

function ExecutionSections({ order, reload }: Readonly<Pick<Loaded, "order" | "reload">>) {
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
      <CostAndClosure order={order} reload={reload} lines={lines} />
      <Receipts order={order} revisions={revisions} />
    </>
  );
}

function LoadedOrder({ order, progress, update, reload }: Readonly<Loaded>) {
  const started = !!progress.value && progress.value !== "error" && progress.value.reports.length > 0;
  return (
    <div className="order-detail">
      <BackToOrders />
      <button type="button" onClick={() => window.print()}>
        Imprimir OS
      </button>
      <Summary order={order} />
      <div className="order-columns">
        <OrderRelease key={"stage-" + order.status} order={order} started={started} update={update} />
        {!order.partial && (
          <>
            <OrderMaterials key={"materials-" + order.status} order={order} progress={progress} />
            <ExecutionSections order={order} reload={reload} />
          </>
        )}
        <OrderPieces order={order} />
      </div>
    </div>
  );
}

/** Ordem de produção: liberação, materiais, conferência, custeio do intermediário, encerramento e roteiro. */
export function OrderDetail({ orderId }: Readonly<{ orderId: string }>) {
  const api = useApi();
  const result = useRead<Order>(api, productionPaths.order(orderId));
  const released = result.value && result.value !== "error" && result.value.status === "released";
  const progress = useRead<Execution>(api, released ? productionPaths.execution(orderId) : null);
  const order = result.value;
  if (!order || order === "error")
    return (
      <>
        <BackToOrders />
        {order === "error" ? <ProductionError retry={result.reload} /> : <StatusLine>Carregando ordem…</StatusLine>}
      </>
    );
  return <LoadedOrder order={order} progress={progress} update={result.setValue} reload={result.refresh} />;
}
