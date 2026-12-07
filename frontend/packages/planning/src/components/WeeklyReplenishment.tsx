import React from "react";
import { formatDateTime } from "@erp/shared/format/dates";
import { displayQuantity } from "@erp/shared/format/quantity";
import { useLiveRefresh } from "@erp/shared/reads/useLiveRefresh";
import { useRead, useSnapshotExpiry } from "@erp/shared/reads/useRead";
import { useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { planningPaths, type WeeklySnapshot } from "../api";

const REFRESH_MS = 60_000;

const columns = ["Material", "Físico", "Reservado", "Livre", "Consumo"];

function WeeklyTable({ rows }: Readonly<{ rows: WeeklySnapshot["rows"] }>) {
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

/** O resumo carregado, a consulta em andamento ou a falha com nova tentativa. */
function WeekContent({ value, reload }: Readonly<{ value: WeeklySnapshot | "error" | null; reload: () => void }>) {
  const timeZone = useTimeZone();
  if (value === "error") return <ReadError retry={reload} />;
  if (!value) return <p>Consultando consumo…</p>;
  return (
    <>
      <p>
        Últimas 168 horas · <time dateTime={value.asOf}>{formatDateTime(value.asOf, timeZone, true)}</time>
      </p>
      <WeeklyTable rows={value.rows} />
    </>
  );
}

/** Janela móvel de 168 horas, revalidada no foco, a cada minuto e quando a primeira baixa sai da janela. */
export function WeeklyReplenishment() {
  const api = useApi();
  const { revision } = useLiveRefresh(REFRESH_MS);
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
      <WeekContent value={week.value} reload={week.reload} />
    </section>
  );
}
