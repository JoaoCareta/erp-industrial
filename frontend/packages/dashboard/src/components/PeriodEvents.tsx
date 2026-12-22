import React from "react";
import { formatDate, formatDateTime } from "@erp/shared/format/dates";
import { routes } from "@erp/shared/navigation/routes";
import { usePlantSession, useTimeZone } from "@erp/shared/session/PlantSession";
import { LiveValue } from "@erp/shared/ui/LiveValue";
import { dashboardAccess } from "../domain/access";
import { eventAmount, eventGroups, eventTotal, type ShiftEvent } from "../domain/indicators";

function EventLink({ event: e, kind }: Readonly<{ event: ShiftEvent; kind: string }>) {
  const { navigate } = usePlantSession();
  if (e.orderId) {
    const orderId = e.orderId;
    return <button onClick={() => navigate(routes.order(orderId))}>Abrir OS</button>;
  }
  const id = e.recordId ?? e.sourceId;
  const sale = kind === "sale";
  return (
    <button onClick={() => navigate(sale ? routes.sale(id) : routes.purchase(id))}>
      Abrir {sale ? "venda" : "compra"}
    </button>
  );
}

/** Movimentos do período por grupo, com o total no resumo e o vínculo de cada lançamento. */
export function PeriodEvents({ events }: Readonly<{ events: ShiftEvent[] }>) {
  const { showKind } = dashboardAccess(usePlantSession().plant);
  const timeZone = useTimeZone();
  return (
    <div className="shift-events">
      {eventGroups
        .filter((group) => showKind(group.kind))
        .map(({ kind, label }) => {
          const rows = events.filter((e) => e.kind === kind);
          return (
            <details key={kind}>
              <summary>
                {label} · <LiveValue>{eventTotal(kind, rows)}</LiveValue>
                {kind === "sale" && " · data da venda"}
              </summary>
              {kind === "sale" && (
                <p>Quantidade dos pedidos pela data da venda registrada; a venda cancelada fica de fora.</p>
              )}
              {rows.length ? (
                <ul className="shift-postings">
                  {rows.map((e) => (
                    <li key={e.sourceId}>
                      <span>
                        <time dateTime={e.date}>
                          {e.date.includes("T") ? formatDateTime(e.date, timeZone) : formatDate(e.date)}
                        </time>
                        {" · "}
                        {e.label} · {eventAmount(e)}
                      </span>
                      <EventLink event={e} kind={kind} />
                    </li>
                  ))}
                </ul>
              ) : (
                <p>Sem movimentos no período.</p>
              )}
            </details>
          );
        })}
    </div>
  );
}
