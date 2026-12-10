import React from "react";
import { formatDateTime } from "@erp/shared/format/dates";
import { useAllowed, useTimeZone } from "@erp/shared/session/PlantSession";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { pendingCounts } from "../domain/excess";
import { consumptionLabel, type Execution, type StageReport } from "../domain/execution";
import type { WorkTarget } from "../domain/kanban";
import { ReportReversal } from "./ReportReversal";

/**
 * Sem [target], a OS inteira: cada apontamento diz a peça (ou o produto) e a etapa. [notice] é o retorno do último estorno,
 * para a tela que não tem outro lugar de aviso.
 */
type Props = { work: Execution; target?: WorkTarget; reversed: () => void; notice?: string };

/** A peça e a etapa do apontamento, pelos índices do roteiro da OS. */
function stageName(work: Execution, report: StageReport) {
  const piece = work.pieces.find((p) => p.pieceIndex === report.pieceIndex);
  return [piece?.name, piece?.steps.find((s) => s.stepIndex === report.stepIndex)?.name].filter(Boolean).join(" · ");
}

/**
 * Os apontamentos da etapa, ou de toda a OS, do mais recente; quem corrige a OS estorna o apontamento errado, e o estornado
 * fica marcado.
 */
export function StageHistory({ work, target, reversed, notice }: Readonly<Props>) {
  const timeZone = useTimeZone();
  const opensOrders = useAllowed("orders.open", "production.read");
  const corrects = useAllowed("orders.correct.unit", "production.correct");
  const reports = target
    ? work.reports.filter((r) => r.pieceIndex === target.pieceIndex && r.stepIndex === target.stepIndex)
    : work.reports;
  const title = target ? "Apontamentos da etapa" : "Apontamentos";
  // No Kanban, o histórico ocupa o lugar das peças; na OS, as peças estão lá e ele fica numa faixa própria, fora da impressão.
  const place = target ? "order-pieces" : "order-reports no-print";
  return (
    <section className={place + " work-history"} aria-label={title}>
      <h2>{title}</h2>
      {notice && <StatusLine>{notice}</StatusLine>}
      {!reports.length && <p>{target ? "Nenhum apontamento nesta etapa." : "Nenhum apontamento nesta OS."}</p>}
      {reports.map((r) => (
        <div className="work-event" key={r.requestId}>
          <time dateTime={r.occurredAt}>{formatDateTime(r.occurredAt, timeZone)}</time>
          {!target && <span>{stageName(work, r)}</span>}
          <strong>{pendingCounts(r)}</strong>
          {r.actor && <span>{r.actor}</span>}
          {r.consumption.length > 0 && (
            <small>{r.consumption.map((used) => consumptionLabel(work.materials, used)).join(", ")}</small>
          )}
          {r.reversed && <em>Estornado</em>}
          {!r.reversed && opensOrders && corrects && (
            <ReportReversal orderId={work.orderId} report={r} done={reversed} />
          )}
        </div>
      ))}
    </section>
  );
}
