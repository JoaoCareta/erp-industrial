import React from "react";
import { integerFormat } from "../../shared/format/quantity";
import { consumptionLabel, type Execution } from "../domain/execution";
import type { ReportIntent } from "../domain/intents";
import type { WorkTarget } from "../domain/kanban";
import type { ReportCommand } from "./KanbanBoard";
import { ReportForm } from "./ReportForm";

type Props = {
  work: Execution;
  target: WorkTarget;
  available: string;
  command: ReportCommand;
  send: (intent: ReportIntent) => void;
  resume: () => void;
};

const sameStep = (intent: ReportIntent, target: WorkTarget) =>
  intent.orderId === target.orderId &&
  intent.data.pieceIndex === target.pieceIndex &&
  intent.data.stepIndex === target.stepIndex;

/**
 * Um apontamento pendente de outra etapa bloqueia novos apontamentos: a pessoa retoma o pendente
 * antes de registrar outro.
 */
export function ReportArea({ work, target, available, command, send, resume }: Readonly<Props>) {
  const { pending, busy } = command;
  if (pending && sameStep(pending, target))
    return (
      <div className="work-pending">
        <strong>
          {integerFormat.format(pending.data.quantity)} peças
          {pending.data.lost ? " · " + integerFormat.format(pending.data.lost) + " perdidas" : ""}
        </strong>
        {pending.data.consumption && <span>{consumptionLabel(work.materials, pending.data.consumption)}</span>}
        <button className="order-action" disabled={busy} onClick={() => send(pending)}>
          {busy ? "Enviando…" : "Reenviar apontamento"}
        </button>
      </div>
    );
  if (pending) return <button onClick={resume}>Retomar apontamento</button>;
  if (target.finished || available === "0") return null;
  return (
    <ReportForm
      materials={work.materials}
      available={available}
      save={(quantity, consumption, lost) => {
        const data = { pieceIndex: target.pieceIndex, stepIndex: target.stepIndex, quantity, consumption };
        send({ orderId: work.orderId, requestId: crypto.randomUUID(), data: lost ? { ...data, lost } : data });
      }}
    />
  );
}
