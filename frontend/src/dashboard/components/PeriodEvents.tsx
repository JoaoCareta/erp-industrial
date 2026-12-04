import React from "react";
import { formatDateTime } from "../../shared/format/dates";
import { routes } from "../../shared/navigation/routes";
import { usePlantSession, useTimeZone } from "../../shared/session/PlantSession";
import { dashboardAccess } from "../domain/access";
import { eventGroups, eventTotal, type ShiftEvent } from "../domain/indicators";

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
                {label} · {eventTotal(kind, rows)}
                {kind === "sale" && " · data da venda"}
              </summary>
              {kind === "sale" && (
                <p>Quantidade bruta dos pedidos pela data da venda registrada, inclusive pedidos cancelados.</p>
              )}
              {rows.length ? (
                <ul>
                  {rows.map((e) => (
                    <li key={e.sourceId}>
                      <time dateTime={e.date}>{e.date.includes("T") ? formatDateTime(e.date, timeZone) : e.date}</time>
                      {" · "}
                      {e.label} · {e.quantity} {e.unit}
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
