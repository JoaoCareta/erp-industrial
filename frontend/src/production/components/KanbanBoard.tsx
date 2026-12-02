import React, { useState } from "react";
import { useIdempotentCommand } from "../../shared/commands/useIdempotentCommand";
import { useAllowed, useCommandKey, usePermission } from "../../shared/session/PlantSession";
import { parseReport, type ReportIntent } from "../domain/intents";
import type { WorkTarget } from "../domain/kanban";
import { Board } from "./Board";
import { ReportHistory } from "./ReportHistory";
import { StageWork } from "./StageWork";
import "../kanban.css";

export type ReportCommand = ReturnType<typeof useIdempotentCommand<ReportIntent>>;

/**
 * Quadro e etapa compartilham o apontamento pendente: ele sobrevive à navegação e à recarga e só
 * sai da fila quando o servidor confirma ou recusa.
 */
export function KanbanBoard({ orderId = "", stage = "" }: { orderId?: string; stage?: string }) {
  const canReport = useAllowed("board.report", "production.report");
  const canAudit = usePermission("access.operations");
  const command = useIdempotentCommand(useCommandKey("production.report"), parseReport);
  const [target, select] = useState<WorkTarget | null>(null);
  const [order, filterOrder] = useState(orderId);
  const [lane, filterStage] = useState(stage);
  const { pending } = command;
  function resume() {
    if (pending)
      select({ orderId: pending.orderId, pieceIndex: pending.data.pieceIndex, stepIndex: pending.data.stepIndex });
  }
  if (target)
    return (
      <StageWork
        key={JSON.stringify(target)}
        target={target}
        canReport={canReport}
        back={() => select(null)}
        command={command}
        resume={resume}
      />
    );
  return (
    <>
      <Board
        select={select}
        orderId={order}
        stage={lane}
        filterStage={filterStage}
        filterOrder={(id) => {
          filterOrder(id);
          filterStage("");
        }}
        resume={canReport && pending ? resume : undefined}
      />
      {canAudit && <ReportHistory />}
    </>
  );
}
