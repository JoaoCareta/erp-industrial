import React from "react";
import { useTimeZone } from "@erp/shared/session/PlantSession";
import { LiveValue } from "@erp/shared/ui/LiveValue";
import { depart } from "@erp/shared/ui/motion";
import { focusOnMount } from "@erp/shared/ui/forms";
import { cardCount, fromStockNote, overReported, overReportedNote, partnerNote, stockAccount } from "../domain/excess";
import { orderNumber, stepPercent } from "../domain/execution";
import { cardKey, finishedLabel, stageLabel, targetOf, type Card, type WorkTarget } from "../domain/kanban";
import { runningCard } from "../domain/starts";

export const isCard = (target: WorkTarget | null, { order, piece, step, finished }: Card) =>
  target?.orderId === order.orderId &&
  target.pieceIndex === piece.pieceIndex &&
  target.stepIndex === step.stepIndex &&
  !!target.finished === finished;

/** Desde quando a etapa está em andamento e, para quem pode ver, quem a iniciou. */
function Running({ step }: Readonly<Pick<Card, "step">>) {
  const running = runningCard(step, new Date(), useTimeZone());
  if (!running) return null;
  return (
    <span className="card-running">
      {running.since}
      {running.people && <small>{running.people}</small>}
    </span>
  );
}

/** O que há para fazer, em alerta e com o motivo quando é negativo, a conta do estoque e o que está com terceiros. */
function Counts({ card }: Readonly<{ card: Card }>) {
  const { step, finished } = card;
  const short = !finished && overReported(step);
  const notes = finished ? [] : [fromStockNote(step), stockAccount(card) || partnerNote(step)].filter(Boolean);
  return (
    <>
      <span className={short ? "card-quantity is-short" : "card-quantity"}>
        <LiveValue id={"card/" + cardKey(targetOf(card))}>{cardCount(card)}</LiveValue>
        {short && <small>{overReportedNote}</small>}
      </span>
      {notes.map((note) => (
        <span key={note} className="card-stock">
          {note}
        </span>
      ))}
    </>
  );
}

/** O cartão de uma peça numa etapa; [returned]: a pessoa acabou de voltar dele, e o foco também volta. */
export function WorkCard({
  card,
  select,
  returned,
}: Readonly<{ card: Card; select: (target: WorkTarget) => void; returned: boolean }>) {
  const { order, piece, step, finished } = card;
  const lane = finished ? finishedLabel : stageLabel(step.name, piece.product);
  const target = targetOf(card);
  const percent = stepPercent(step.completed, piece.total);
  return (
    <button
      type="button"
      className="work-card"
      ref={returned ? focusOnMount : undefined}
      data-card={cardKey(target)}
      onClick={(e) => {
        depart(order.orderId, e.currentTarget.firstElementChild);
        select(target);
      }}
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
      <Counts card={card} />
      {!finished && <Running step={step} />}
      <span className="card-progress">
        <progress aria-label="Progresso desta etapa" max={100} value={percent} />
        <small>{percent}%</small>
      </span>
    </button>
  );
}
