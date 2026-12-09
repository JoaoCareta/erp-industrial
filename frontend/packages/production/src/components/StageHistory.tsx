import React from "react";
import { formatDateTime } from "@erp/shared/format/dates";
import { integerFormat } from "@erp/shared/format/quantity";
import { useAllowed, useTimeZone } from "@erp/shared/session/PlantSession";
import { consumptionLabel, type Execution } from "../domain/execution";
import type { WorkTarget } from "../domain/kanban";
import { ReportReversal } from "./ReportReversal";

type Props = { work: Execution; target: WorkTarget; reversed: () => void };

/** Os apontamentos da etapa, do mais recente; quem corrige a OS estorna o apontamento errado, e o estornado fica marcado. */
export function StageHistory({ work, target, reversed }: Readonly<Props>) {
  const timeZone = useTimeZone();
  const opensOrders = useAllowed("orders.open", "production.read");
  const corrects = useAllowed("orders.correct.unit", "production.correct");
  const reports = work.reports.filter((r) => r.pieceIndex === target.pieceIndex && r.stepIndex === target.stepIndex);
  return (
    <section className="order-pieces work-history" aria-label="Apontamentos da etapa">
      <h2>Apontamentos da etapa</h2>
      {!reports.length && <p>Nenhum apontamento nesta etapa.</p>}
      {reports.map((r) => (
        <div className="work-event" key={r.requestId}>
          <time dateTime={r.occurredAt}>{formatDateTime(r.occurredAt, timeZone)}</time>
          <strong>
            {integerFormat.format(r.quantity)} peças
            {r.lost ? " · " + integerFormat.format(r.lost) + " perdidas" : ""}
          </strong>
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
