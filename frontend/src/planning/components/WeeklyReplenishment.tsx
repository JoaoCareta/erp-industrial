import React from "react";
import { formatDateTime } from "../../shared/format/dates";
import { displayQuantity } from "../../shared/format/quantity";
import { useLiveRefresh } from "../../shared/reads/useLiveRefresh";
import { useRead, useSnapshotExpiry } from "../../shared/reads/useRead";
import { useApi, useTimeZone } from "../../shared/session/PlantSession";
import { ReadError } from "../../shared/ui/ReadError";
import { planningPaths, type WeeklySnapshot } from "../api";

const columns = ["Material", "Físico", "Reservado", "Livre", "Consumo"];

function WeeklyTable({ rows }: { rows: WeeklySnapshot["rows"] }) {
  if (!rows.length) return <p>0 materiais nesta fábrica.</p>;
  return (
    <table className="weekly-table">
      <thead>
        <tr>
          {columns.map((label) => (
            <th key={label} scope="col">
              {label}
            </th>
          ))}
        </tr>
      </thead>
      <tbody>
        {rows.map((m) => (
          <tr key={m.materialId}>
            <th scope="row">
              <span>{m.name}</span>
              <small>{m.reorder ? "Repor" : "Saldo suficiente"}</small>
            </th>
            <td data-label="Físico">{displayQuantity(m.physical, m.unit)}</td>
            <td data-label="Reservado">{displayQuantity(m.reserved, m.unit)}</td>
            <td data-label="Livre">{displayQuantity(m.available, m.unit)}</td>
            <td data-label="Consumo">{displayQuantity(m.consumed, m.unit)}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

/** Janela móvel de 168 horas, revalidada no foco, a cada minuto e quando a primeira baixa sai da janela. */
export function WeeklyReplenishment() {
  const api = useApi();
  const timeZone = useTimeZone();
  const { revision } = useLiveRefresh(60000);
  const week = useRead<WeeklySnapshot>(api, planningPaths.weekly, revision);
  const snapshot = week.value && week.value !== "error" ? week.value : null;
  useSnapshotExpiry(snapshot, week.reload);
  return (
    <section className="planning-week">
      <header>
        <h2>Resumo semanal de reposição</h2>
        <button type="button" onClick={week.reload}>
          Atualizar resumo
        </button>
      </header>
      {week.value === "error" ? (
        <ReadError retry={week.reload} />
      ) : !week.value ? (
        <p>Consultando consumo…</p>
      ) : (
        <>
          <p>
            Últimas 168 horas ·{" "}
            <time dateTime={week.value.asOf}>{formatDateTime(week.value.asOf, timeZone, true)}</time>
          </p>
          <WeeklyTable rows={week.value.rows} />
        </>
      )}
    </section>
  );
}
