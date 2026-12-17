import React from "react";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { productionPaths } from "../api";
import { cardCount, fromStockNote, partnerNote } from "../domain/excess";
import { orderNumber, stepPercent, type Execution } from "../domain/execution";
import { finishedLabel, laneKey, lanesFor, stageLabel, type Card, type Lane, type WorkTarget } from "../domain/kanban";
import { runningCard } from "../domain/starts";
import { ProductionError } from "./common";
import { StatusLine } from "@erp/shared/ui/StatusLine";

type Props = {
  select: (target: WorkTarget) => void;
  orderId: string;
  stage: string;
  filterOrder: (id: string) => void;
  filterStage: (name: string) => void;
  resume?: () => void;
};

function WorkCard({
  card,
  select,
}: Readonly<{
  card: Card;
  select: (target: WorkTarget) => void;
}>) {
  const { order, piece, step, finished } = card;
  const stock = fromStockNote(step);
  const partner = finished ? "" : partnerNote(step);
  const lane = finished ? finishedLabel : stageLabel(step.name, piece.product);
  const percent = stepPercent(step.completed, piece.total);
  const timeZone = useTimeZone();
  const running = finished ? null : runningCard(step, new Date(), timeZone);
  return (
    <button
      className="work-card"
      onClick={() =>
        select({ orderId: order.orderId, pieceIndex: piece.pieceIndex, stepIndex: step.stepIndex, finished })
      }
      aria-label={[orderNumber(order.number), piece.name, lane].join(" · ")}
    >
      <span className="order-number">{orderNumber(order.number)}</span>
      <strong>{piece.name}</strong>
      {!piece.product && <span className="card-product">{order.productName}</span>}
      {step.fields?.map((field) => (
        <span key={field.label}>
          {field.label} · {field.value}
        </span>
      ))}
      <span className="card-quantity">{cardCount(card)}</span>
      {stock && !finished && <span className="card-stock">{stock}</span>}
      {partner && <span className="card-stock">{partner}</span>}
      {running && (
        <span className="card-running">
          {running.since}
          {running.people && <small>{running.people}</small>}
        </span>
      )}
      <span className="card-progress">
        <progress aria-label="Progresso desta etapa" max={100} value={percent} />
        <small>{percent}%</small>
      </span>
    </button>
  );
}

/** A primeira etapa, as seguintes e as concluídas têm cores diferentes. */
function laneTone(lane: Lane, index: number): string {
  if (lane.finished) return "done";
  return index === 0 ? "first" : "next";
}

function Lanes({
  lanes,
  stage,
  select,
}: Readonly<{ lanes: Lane[]; stage: string; select: (target: WorkTarget) => void }>) {
  return (
    <fieldset className="kanban-lanes" aria-label="Etapas do roteiro">
      {lanes
        .filter((lane) => !stage || laneKey(lane) === stage)
        .map((lane, index) => (
          <section
            key={laneKey(lane)}
            aria-label={stageLabel(lane.name, lane.product)}
            className="kanban-lane"
            data-tone={laneTone(lane, index)}
          >
            <header>
              <h2>{stageLabel(lane.name, lane.product)}</h2>
              <span aria-label={lane.cards.length + " cartões"}>{lane.cards.length}</span>
            </header>
            {lane.cards.map((card) => (
              <WorkCard
                key={card.order.orderId + "/" + card.piece.pieceIndex + "/" + card.step.stepIndex}
                card={card}
                select={select}
              />
            ))}
            {!lane.cards.length && <p className="lane-empty">Sem peças nesta etapa</p>}
          </section>
        ))}
    </fieldset>
  );
}

function Filters({
  orders,
  lanes,
  orderId,
  stage,
  filterOrder,
  filterStage,
}: Readonly<Props & { orders: Execution[]; lanes: Lane[] }>) {
  return (
    <div className="kanban-tools">
      <label>
        Filtrar por OS{" "}
        <select value={orderId} onChange={(e) => filterOrder(e.target.value)}>
          <option value="">Todas as ordens</option>
          {orders.map((order) => (
            <option value={order.orderId} key={order.orderId}>
              {orderNumber(order.number)} · {order.productName}
            </option>
          ))}
        </select>
      </label>
      <label>
        Filtrar por etapa{" "}
        <select value={stage} onChange={(e) => filterStage(e.target.value)}>
          <option value="">Todas as etapas</option>
          {lanes.map((lane) => (
            <option key={laneKey(lane)} value={laneKey(lane)}>
              {stageLabel(lane.name, lane.product)}
            </option>
          ))}
        </select>
      </label>
    </div>
  );
}

function BoardContent(
  props: Readonly<Props & { orders: Execution[] | "error" | null; lanes: Lane[]; reload: () => void }>,
) {
  const { orders, lanes, reload } = props;
  if (orders === null) return <StatusLine>Carregando quadro…</StatusLine>;
  if (orders === "error") return <ProductionError retry={reload} />;
  if (!orders.length) return <p className="order-empty">Nenhuma OS liberada nesta unidade.</p>;
  return (
    <>
      <Filters {...props} orders={orders} lanes={lanes} />
      <Lanes lanes={lanes} stage={props.stage} select={props.select} />
    </>
  );
}

export function Board(props: Readonly<Props>) {
  const api = useApi();
  const read = useRead<Execution[]>(api, productionPaths.kanban);
  const orders = read.value;
  const { orderId, resume } = props;
  const lanes = Array.isArray(orders) ? lanesFor(orders.filter((order) => !orderId || order.orderId === orderId)) : [];
  return (
    <div className="work-board">
      <div className="kanban-title">
        <div>
          <h1>Kanban de produção</h1>
          <p>Peças disponíveis por etapa de fabricação.</p>
        </div>
        <div className="row">
          {resume && (
            <button className="order-action" onClick={resume}>
              Retomar apontamento
            </button>
          )}
          <button onClick={read.reload}>Atualizar quadro</button>
        </div>
      </div>
      <BoardContent {...props} orders={orders} lanes={lanes} reload={read.reload} />
    </div>
  );
}
