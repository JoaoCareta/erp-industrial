import React from "react";
import { integerFormat } from "../../shared/format/quantity";
import { useRead } from "../../shared/reads/useRead";
import { useApi } from "../../shared/session/PlantSession";
import { productionPaths } from "../api";
import { orderNumber, stepPercent, type Execution } from "../domain/execution";
import { finishedLabel, laneKey, lanesFor, type Card, type Lane, type WorkTarget } from "../domain/kanban";
import { ProductionError } from "./common";

type Props = {
  select: (target: WorkTarget) => void;
  orderId: string;
  stage: string;
  filterOrder: (id: string) => void;
  filterStage: (name: string) => void;
  resume?: () => void;
};

function WorkCard({
  card: { order, piece, step, finished },
  select,
}: {
  card: Card;
  select: (target: WorkTarget) => void;
}) {
  const lane = finished ? finishedLabel : step.name;
  const percent = stepPercent(step.completed, piece.total);
  const quantity = integerFormat.format(BigInt(finished ? step.completed : step.available));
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
      <span className="card-product">{order.productName}</span>
      {step.fields?.map((field) => (
        <span key={field.label}>
          {field.label} · {field.value}
        </span>
      ))}
      <span className="card-quantity">
        {quantity} {finished ? "concluídas" : "disponíveis"}
      </span>
      <span className="card-progress">
        <progress aria-label="Progresso desta etapa" max={100} value={percent} />
        <small>{percent}%</small>
      </span>
    </button>
  );
}

function Lanes({ lanes, stage, select }: { lanes: Lane[]; stage: string; select: (target: WorkTarget) => void }) {
  return (
    <div className="kanban-lanes" role="group" aria-label="Etapas do roteiro" tabIndex={0}>
      {lanes
        .filter((lane) => !stage || laneKey(lane) === stage)
        .map((lane, index) => (
          <section
            key={laneKey(lane)}
            aria-label={lane.name}
            className="kanban-lane"
            data-tone={lane.finished ? "done" : index === 0 ? "first" : "next"}
          >
            <header>
              <h2>{lane.name}</h2>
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
    </div>
  );
}

function Filters({
  orders,
  lanes,
  orderId,
  stage,
  filterOrder,
  filterStage,
}: Props & { orders: Execution[]; lanes: Lane[] }) {
  return (
    <div className="kanban-tools">
      <label>
        Filtrar por OS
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
        Filtrar por etapa
        <select value={stage} onChange={(e) => filterStage(e.target.value)}>
          <option value="">Todas as etapas</option>
          {lanes.map((lane) => (
            <option key={laneKey(lane)} value={laneKey(lane)}>
              {lane.name}
            </option>
          ))}
        </select>
      </label>
    </div>
  );
}

export function Board(props: Props) {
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
      {orders === null ? (
        <p role="status">Carregando quadro…</p>
      ) : orders === "error" ? (
        <ProductionError retry={read.reload} />
      ) : !orders.length ? (
        <p className="order-empty">Nenhuma OS liberada nesta unidade.</p>
      ) : (
        <>
          <Filters {...props} orders={orders} lanes={lanes} />
          <Lanes lanes={lanes} stage={props.stage} select={props.select} />
        </>
      )}
    </div>
  );
}
