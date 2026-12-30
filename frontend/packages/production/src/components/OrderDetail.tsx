import React, { useEffect, useState } from "react";
import { IntermediateCost } from "@erp/costs";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, usePermission } from "@erp/shared/session/PlantSession";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import { productionPaths } from "../api";
import { orderNumber, type Execution } from "../domain/execution";
import { followOrder } from "../domain/listView";
import type { ConsumptionSummary, Order } from "../domain/order";
import { ClosureReview, closureRows } from "./ClosureReview";
import { BackToOrders, ProductionError, Unopened } from "./common";
import { ConsumptionBadge } from "./ConsumptionBadge";
import { OrderConsumption } from "./OrderConsumption";
import { OrderMaterials } from "./OrderMaterials";
import { OrderPanel, type OrderTab } from "./OrderPanel";
import { OrderPieces } from "./OrderPieces";
import { Receipts, useCostsShown } from "./OrderReceipts";
import { OrderRelease } from "./OrderRelease";
import { OrderActions, OrderSummary } from "./OrderSummary";
import { ShortageNotice } from "./ShortageNotice";
import { StageHistory } from "./StageHistory";
import { useShortages } from "./useShortages";

type Loaded = {
  order: Order;
  progress: { value: Execution | "error" | null; reload: () => void; refresh: () => void };
  update: (order: Order) => void;
  reload: () => void;
};

/** Custeio do intermediário e conferências, que se releem uma à outra. */
function ExecutionSections({ order }: Readonly<{ order: Order }>) {
  const [lines, setLines] = useState(0);
  const [receipts, setReceipts] = useState(0);
  const canClose = usePermission("production.close");
  const canCost = useCostsShown(order);
  const revisions = {
    lines,
    receipts,
    refreshLines: () => setLines((n) => n + 1),
    refreshReceipts: () => setReceipts((n) => n + 1),
  };
  return (
    <>
      {order.output && canCost && (
        <IntermediateCost
          key={order.status}
          orderId={order.id}
          unitCode={order.output.unitCode}
          canEstimate={canClose && order.status !== "closed"}
          revision={lines}
          onEstimated={revisions.refreshReceipts}
        />
      )}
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
  retry,
}: Readonly<{ progress: Execution | "error" | null; reversed: () => void; closed: boolean; retry: () => void }>) {
  const [notice, setNotice] = useState("");
  if (progress === "error") return <ProductionError retry={retry} part="os apontamentos da OS" />;
  if (!progress) return null;
  const done = () => {
    setNotice("Apontamento estornado.");
    reversed();
  };
  return <StageHistory work={progress} reversed={done} notice={notice} started={() => setNotice("")} locked={closed} />;
}

/** Quem encerra lê por que o botão não apareceu: a conferência depende do consumo. */
function ClosureUnread({
  summary,
  retry,
}: Readonly<{ summary: ConsumptionSummary | "error" | null; retry: () => void }>) {
  return summary === "error" && <ProductionError retry={retry} part="o consumo da OS para o encerramento" />;
}

/** O encerramento, aberto pelo botão do alto; [available]: a pessoa encerra e a conferência dos materiais já chegou. */
function ClosureArea({
  order,
  available,
  closure,
  hidden,
  done,
}: Readonly<{
  order: Order;
  available: boolean;
  closure: ReturnType<typeof closureRows>;
  hidden: boolean;
  done: () => void;
}>) {
  const costs = useCostsShown(order);
  return (
    <EntryArea open={available}>
      {closure && (
        <ClosureReview
          key={closure.map((row) => row.materialId + row.leftover).join()}
          order={order}
          defaults={closure}
          costs={costs}
          hidden={hidden}
          done={done}
        />
      )}
    </EntryArea>
  );
}

/** O título da janela é o número da OS (ao sair, a casca repõe o da tela), e a lista volta na aba em que ela está. */
function useOpenedOrder(order: Order) {
  const title = orderNumber(order.number) + " · ERP Fábrica";
  useEffect(() => {
    document.title = title;
  }, [title]);
  useEffect(() => {
    followOrder(order);
  }, [order]);
}

const hasReports = (progress: Loaded["progress"]["value"]) =>
  !!progress && progress !== "error" && progress.reports.length > 0;

function LoadedOrder({ order, progress, update, reload }: Readonly<Loaded>) {
  const tracked = !order.partial && order.status !== "draft";
  const consumption = useRead<ConsumptionSummary>(useApi(), tracked ? productionPaths.consumption(order.id) : null);
  const [tab, setTab] = useState<OrderTab>("order");
  const [closing, setClosing] = useState(false);
  const shortages = useShortages(order);
  const summary = consumption.value;
  const closure = closureRows(summary, progress.value);
  const closes = usePermission("production.close") && !order.partial && order.status === "released";
  const canClose = closes && !!closure;
  useOpenedOrder(order);
  const showsClosure = closing && tab === "order";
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
      <OrderActions
        closing={canClose ? showsClosure : null}
        close={() => {
          setClosing(!showsClosure);
          setTab("order");
        }}
      />
      <OrderSummary order={order} />
      {shortages.problem}
      <ShortageNotice items={shortages.items} actions={!shortages.problem} />
      {closes && <ClosureUnread summary={summary} retry={consumption.reload} />}
      {summary && summary !== "error" && <ConsumptionBadge summary={summary} open={() => setTab("consumption")} />}
      <OrderPanel
        tracked={tracked}
        tab={tab}
        choose={setTab}
        consumption={<OrderConsumption summary={summary} retry={consumption.reload} />}
      >
        <div hidden={tab !== "order"}>
          <ClosureArea order={order} available={canClose} closure={closure} hidden={!closing} done={closed} />
        </div>
        <div className="order-columns" hidden={tab !== "order"}>
          <OrderRelease
            key={"stage-" + order.status}
            order={order}
            started={hasReports(progress.value)}
            lacking={shortages.items.length > 0}
            update={update}
          />
          {!order.partial && (
            <>
              <OrderMaterials order={order} progress={progress} summary={summary} rows={shortages.rows} />
              <ExecutionSections order={order} />
            </>
          )}
          <OrderPieces order={order} />
          <OrderReports
            progress={progress.value}
            reversed={reversed}
            closed={order.status === "closed"}
            retry={progress.reload}
          />
        </div>
      </OrderPanel>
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
