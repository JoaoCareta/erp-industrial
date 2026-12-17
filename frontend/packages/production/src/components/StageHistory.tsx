import React, { useState } from "react";
import { formatDateTime } from "@erp/shared/format/dates";
import { useAllowed, useTimeZone } from "@erp/shared/session/PlantSession";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { partnerWork, reportCounts } from "../domain/excess";
import { consumptionLabel, type Execution, type StageReport } from "../domain/execution";
import type { WorkTarget } from "../domain/kanban";
import { workedLabel } from "../domain/starts";
import { ReportReversal } from "./ReportReversal";

/**
 * Sem [target], a OS inteira: cada apontamento diz a peça (ou o produto) e a etapa. [notice] é o retorno do último estorno,
 * para a tela que não tem outro lugar de aviso; [started] avisa a tela que um estorno começou, para ela apagar o aviso anterior.
 * [locked] (a OS encerrada) mostra os apontamentos sem o estorno.
 */
type Props = {
  work: Execution;
  target?: WorkTarget;
  reversed: () => void;
  notice?: string;
  started: () => void;
  locked?: boolean;
};

/** A peça e a etapa do apontamento, pelos índices do roteiro da OS. */
function stageOf(work: Execution, report: Pick<StageReport, "pieceIndex" | "stepIndex">) {
  const piece = work.pieces.find((p) => p.pieceIndex === report.pieceIndex);
  return { piece, step: piece?.steps.find((s) => s.stepIndex === report.stepIndex) };
}

/** Terceiro dia, Q2-06: o que o terceiro devolveu e perdeu entra na etapa sem apontamento (R1-07); a linha o diz. */
function partnerOf(work: Execution, target: WorkTarget, reports: StageReport[]) {
  const { step } = stageOf(work, target);
  return step ? partnerWork(step, reports) : "";
}

/** Q2-04: o apontamento baixou material (o da visão do setor não traz o consumo, e a OS parcial o cita como antes). */
const consumedBy = (work: Execution, report: StageReport) =>
  !!work.partial || report.consumption.some((used) => Number(used.quantity) > 0);

/** Início e fim da tarefa: o tempo do apontamento, medido ou informado; nada no apontamento sem tempo. */
function WorkedTime({ report, timeZone }: Readonly<{ report: StageReport; timeZone: string }>) {
  const label = workedLabel(report, timeZone);
  return label ? <span className="event-time">{label}</span> : null;
}

function stageName(work: Execution, report: StageReport) {
  const { piece, step } = stageOf(work, report);
  return [piece?.name, step?.name].filter(Boolean).join(" · ");
}

/**
 * Os apontamentos da etapa, ou de toda a OS, do mais recente; quem tem "Estornar apontamento" no setor da etapa estorna o
 * apontamento errado (dia na fábrica, A2-15), e o estornado fica marcado.
 */
export function StageHistory({ work, target, reversed, notice, started, locked = false }: Readonly<Props>) {
  const timeZone = useTimeZone();
  // A recusa da última tentativa, só sobre o andamento em que ela aconteceu: um estorno ou apontamento que vale troca o
  // andamento, e a recusa antiga some (só a mensagem da última ação fica).
  const [refusal, setRefusal] = useState<{ id: string; text: string; work: Execution } | null>(null);
  const start = () => {
    setRefusal(null);
    started();
  };
  const reverses = useAllowed("board.reverse", "production.correct");
  const reversible = (r: StageReport) => reverses && stageOf(work, r).step?.canReverse !== false;
  const reports = target
    ? work.reports.filter((r) => r.pieceIndex === target.pieceIndex && r.stepIndex === target.stepIndex)
    : work.reports;
  const partner = target ? partnerOf(work, target, reports) : "";
  const title = target ? "Apontamentos da etapa" : "Apontamentos";
  // No Kanban, o histórico ocupa o lugar das peças; na OS, as peças estão lá e ele fica numa faixa própria, fora da impressão.
  const place = target ? "order-pieces" : "order-reports no-print";
  return (
    <section className={place + " work-history"} aria-label={title}>
      <h2>{title}</h2>
      {notice && <StatusLine>{notice}</StatusLine>}
      {partner && <div className="work-event">{partner}</div>}
      {!reports.length && !partner && (
        <p>{target ? "Nenhum apontamento nesta etapa." : "Nenhum apontamento nesta OS."}</p>
      )}
      {reports.map((r) => (
        <div className="work-event" key={r.requestId}>
          <time dateTime={r.occurredAt}>{formatDateTime(r.occurredAt, timeZone)}</time>
          {!target && <span>{stageName(work, r)}</span>}
          <strong>{reportCounts(work, r)}</strong>
          {r.actor && <span>{r.actor}</span>}
          {r.consumption.length > 0 && (
            <small>{r.consumption.map((used) => consumptionLabel(work.materials, used)).join(", ")}</small>
          )}
          <WorkedTime report={r} timeZone={timeZone} />
          {r.reversed && <em>Estornado</em>}
          {!r.reversed && !locked && reversible(r) && (
            <ReportReversal
              orderId={work.orderId}
              report={r}
              kits={!!stageOf(work, r).piece?.product}
              consumed={consumedBy(work, r)}
              done={reversed}
              start={start}
              refused={(text) => setRefusal({ id: r.requestId, text, work })}
            />
          )}
          {refusal?.id === r.requestId && refusal.work === work && <p role="alert">{refusal.text}</p>}
        </div>
      ))}
    </section>
  );
}
