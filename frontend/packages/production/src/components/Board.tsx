import React, { useEffect, useRef, useState } from "react";
import { useRead } from "@erp/shared/reads/useRead";
import { useRows } from "@erp/shared/reads/useRows";
import { useApi } from "@erp/shared/session/PlantSession";
import { productionPaths } from "../api";
import { orderNumber, type Execution } from "../domain/execution";
import { chosenLane, laneKey, lanesFor, journey, stageLabel, type Lane, type WorkTarget } from "../domain/kanban";
import { isCard, WorkCard } from "./WorkCard";
import { RefreshButton } from "@erp/shared/ui/RefreshButton";
import { LiveValue } from "@erp/shared/ui/LiveValue";
import { Loading } from "@erp/shared/ui/Loading";
import { travel } from "@erp/shared/ui/motion";
import { itemAt } from "@erp/shared/domain/itemAt";

type Props = {
  select: (target: WorkTarget) => void;
  orderId: string;
  stage: string;
  filterOrder: (id: string) => void;
  filterStage: (name: string) => void;
  resume?: () => void;
  /** O cartão de onde a pessoa voltou recebe o foco. */
  left: WorkTarget | null;
  /** A etapa recém-apontada, até as peças dela chegarem à seguinte ([landed]). */
  reported: WorkTarget | null;
  landed: () => void;
};

/** O cartão da etapa seguinte sai do cartão apontado ou, se ele esvaziou, do alto da raia dele. */
function useTravel(lanes: Lane[], reported: WorkTarget | null, landed: () => void) {
  const board = useRef<HTMLFieldSetElement>(null);
  useEffect(() => {
    if (!reported || !board.current) return;
    const find = (name: "card" | "lane", key: string) =>
      [...(board.current?.querySelectorAll<HTMLElement>(`[data-${name}]`) ?? [])].find(
        (el) => el.dataset[name] === key,
      );
    const path = journey(lanes, reported);
    const card = path && find("card", path.to);
    const from = path && (find("card", path.card) ?? find("lane", path.lane));
    if (card && from) travel(card, from.getBoundingClientRect());
    landed();
  }, [lanes, reported, landed]);
  return board;
}

function Lanes({
  lanes,
  stage,
  phone,
  select,
  left,
  reported,
  landed,
}: Readonly<Pick<Props, "stage" | "select" | "left" | "reported" | "landed"> & { lanes: Lane[]; phone: string }>) {
  const board = useTravel(lanes, reported, landed);
  return (
    <fieldset ref={board} className="kanban-lanes" aria-label="Etapas do roteiro">
      {lanes
        .filter((lane) => !stage || laneKey(lane) === stage)
        .map((lane) => (
          <section
            key={laneKey(lane)}
            aria-label={stageLabel(lane.name, lane.product)}
            className="kanban-lane"
            data-lane={laneKey(lane)}
            data-tone={lane.finished ? "done" : undefined}
            data-empty={!lane.cards.length || undefined}
            data-phone={laneKey(lane) === phone || undefined}
          >
            <header>
              <h2>{stageLabel(lane.name, lane.product)}</h2>
              <span aria-label={lane.cards.length + " cartões"}>
                <LiveValue id={"lane/" + laneKey(lane)}>{String(lane.cards.length)}</LiveValue>
              </span>
            </header>
            {lane.cards.map((card) => (
              <WorkCard
                key={card.order.orderId + "/" + card.piece.pieceIndex + "/" + card.step.stepIndex}
                card={card}
                select={select}
                returned={isCard(left, card)}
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
  phone,
  filterOrder,
  filterStage,
}: Readonly<Props & { orders: Execution[]; lanes: Lane[]; phone: string }>) {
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
      <label className="stage-filter">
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
      {/* No celular cabe uma etapa por vez: a escolha é a mesma do filtro, sem "Todas". */}
      <label className="stage-picker">
        Etapa{" "}
        <select value={phone} onChange={(e) => filterStage(e.target.value)}>
          {lanes.map((lane) => (
            <option key={laneKey(lane)} value={laneKey(lane)}>
              {stageLabel(lane.name, lane.product) + " (" + lane.cards.length + ")"}
            </option>
          ))}
        </select>
      </label>
    </div>
  );
}

/** A etapa do celular: a escolhida; senão, a do cartão de onde a pessoa voltou ou a primeira com trabalho. */
function phoneLane(lanes: Lane[], stage: string, left: WorkTarget | null): string {
  if (stage) return stage;
  const lane =
    lanes.find(({ cards }) => cards.some((card) => isCard(left, card))) ?? lanes.find(({ cards }) => cards.length > 0);
  return laneKey(lane ?? itemAt(lanes, 0));
}

function BoardContent(
  props: Readonly<Props & { orders: Execution[] | "error" | null; lanes: Lane[]; problem: React.ReactNode }>,
) {
  const { orders, lanes, problem } = props;
  if (orders === null) return <Loading>Carregando quadro…</Loading>;
  if (orders === "error") return problem;
  if (!orders.length) return <p className="order-empty">Nenhuma OS liberada nesta unidade.</p>;
  const stage = chosenLane(lanes, props.stage);
  const phone = phoneLane(lanes, stage, props.left);
  return (
    <>
      <Filters {...props} orders={orders} stage={stage} phone={phone} />
      <Lanes {...props} stage={stage} phone={phone} />
    </>
  );
}

export function Board(props: Readonly<Props>) {
  const api = useApi();
  const read = useRead<Execution[]>(api, productionPaths.kanban);
  const orders = read.value;
  const { orderId, resume } = props;
  /** A hora da leitura que está na tela. */
  const [seen, setSeen] = useState<{ orders: typeof orders; at: string | null }>({ orders: null, at: null });
  if (seen.orders !== orders) setSeen({ orders, at: Array.isArray(orders) ? new Date().toISOString() : null });
  const { rows, problem } = useRows(read, "Não foi possível carregar o quadro de produção.");
  const lanes = lanesFor(rows.filter((order) => !orderId || order.orderId === orderId));
  return (
    <div className="work-board">
      <div className="page-actions kanban-title">
        <h1>Kanban de produção</h1>
        {resume && (
          <button type="button" className="order-action" onClick={resume}>
            Retomar apontamento
          </button>
        )}
        <RefreshButton at={seen.at} refresh={read.refresh} />
      </div>
      <BoardContent {...props} orders={orders} lanes={lanes} problem={problem} />
    </div>
  );
}
