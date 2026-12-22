import React, { useCallback, useState } from "react";
import { useIdempotentCommand } from "@erp/shared/commands/useIdempotentCommand";
import { LiveMemory } from "@erp/shared/ui/LiveValue";
import { useAllowed, useCommandKey, usePermission } from "@erp/shared/session/PlantSession";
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
export function KanbanBoard({ orderId = "", stage = "" }: Readonly<{ orderId?: string; stage?: string }>) {
  const canReport = useAllowed("board.report", "production.report");
  const canAudit = usePermission("access.operations");
  const command = useIdempotentCommand(useCommandKey("production.report"), parseReport);
  const [target, setTarget] = useState<WorkTarget | null>(null);
  const [order, setOrder] = useState(orderId);
  const [lane, setLane] = useState(stage);
  /** O cartão de onde a pessoa voltou: o quadro devolve o foco a ele. */
  const [left, setLeft] = useState<WorkTarget | null>(null);
  /** A etapa apontada: ao voltar ao quadro, as peças viajam dela para a seguinte. */
  const [reported, setReported] = useState<WorkTarget | null>(null);
  /** As contagens da última vez no quadro, que se desmonta enquanto a etapa está aberta. */
  const [counts] = useState(() => new Map<string, string>());
  const { pending } = command;
  const landed = useCallback(() => setReported(null), []);
  function resume() {
    if (pending)
      setTarget({ orderId: pending.orderId, pieceIndex: pending.data.pieceIndex, stepIndex: pending.data.stepIndex });
  }
  if (target)
    return (
      <StageWork
        key={JSON.stringify(target)}
        target={target}
        canReport={canReport}
        back={() => {
          setLeft(target);
          setTarget(null);
        }}
        command={command}
        resume={resume}
        reported={setReported}
      />
    );
  return (
    <LiveMemory.Provider value={counts}>
      <Board
        select={setTarget}
        orderId={order}
        stage={lane}
        left={left}
        reported={reported}
        landed={landed}
        filterStage={(name) => {
          setLeft(null);
          setLane(name);
        }}
        filterOrder={(id) => {
          setLeft(null);
          setOrder(id);
          setLane("");
        }}
        resume={canReport && pending ? resume : undefined}
      />
      {canAudit && <ReportHistory />}
    </LiveMemory.Provider>
  );
}
