import React from "react";
import { reportCounts } from "../domain/excess";
import { consumptionLabel, type Execution, type ReportData, type StepProgress } from "../domain/execution";
import type { ReportIntent } from "../domain/intents";
import type { WorkTarget } from "../domain/kanban";
import type { ReportCommand } from "./KanbanBoard";
import { ReportForm } from "./ReportForm";

type Props = {
  work: Execution;
  target: WorkTarget;
  step: StepProgress;
  command: ReportCommand;
  send: (intent: ReportIntent) => void;
  resume: () => void;
};

const sameStep = (intent: ReportIntent, target: WorkTarget) =>
  intent.orderId === target.orderId &&
  intent.data.pieceIndex === target.pieceIndex &&
  intent.data.stepIndex === target.stepIndex;

/** O consumo do apontamento pendente na unidade da reserva; a lista nova, o objeto antigo ou nada. */
const pendingConsumption = (work: Execution, consumption: ReportData["consumption"]) =>
  [consumption ?? []]
    .flat()
    .map((used) => consumptionLabel(work.materials, used))
    .filter(Boolean)
    .join(", ");

/**
 * Um apontamento pendente de outra etapa bloqueia novos apontamentos: a pessoa retoma o pendente
 * antes de registrar outro.
 */
export function ReportArea({ work, target, step, command, send, resume }: Readonly<Props>) {
  const { pending, busy } = command;
  const used = pending ? pendingConsumption(work, pending.data.consumption) : "";
  if (pending && sameStep(pending, target))
    return (
      <div className="work-pending">
        <strong>{reportCounts(work, pending.data)}</strong>
        {used && <span>{used}</span>}
        <button className="order-action" disabled={busy} onClick={() => send(pending)}>
          {busy ? "Enviando…" : "Reenviar apontamento"}
        </button>
      </div>
    );
  if (pending) return <button onClick={resume}>Retomar apontamento</button>;
  const piece = work.pieces.find((p) => p.pieceIndex === target.pieceIndex);
  const idle = step.available === "0" && (step.excess ?? "0") === "0";
  if (!piece || target.finished || idle) return null;
  return (
    <ReportForm
      orderId={work.orderId}
      piece={piece}
      step={step}
      subproduct={!!work.subproduct}
      materials={work.materials}
      save={({ quantity, ...extra }, consumption) => {
        const data = { pieceIndex: target.pieceIndex, stepIndex: target.stepIndex, quantity, consumption };
        const sent = Object.fromEntries(Object.entries(extra).filter(([, value]) => value));
        send({ orderId: work.orderId, requestId: crypto.randomUUID(), data: { ...data, ...sent } });
      }}
    />
  );
}
