import React, { useState } from "react";
import type { components } from "../../shared/api/schema";
import { formatDateTime } from "../../shared/format/dates";
import { useRead } from "../../shared/reads/useRead";
import { useApi, useTimeZone } from "../../shared/session/PlantSession";
import { productionPaths } from "../api";
import { orderNumber } from "../domain/execution";
import { ProductionError } from "./common";
import { StatusLine } from "../../shared/ui/StatusLine";

type Entry = components["schemas"]["StageReportEntry"];

/** A tabela, a consulta em andamento, a falha com nova tentativa ou o aviso de histórico vazio. */
function HistoryBody({ entries, reload }: Readonly<{ entries: Entry[] | "error" | null; reload: () => void }>) {
  const timeZone = useTimeZone();
  if (entries === null) return <StatusLine>Consultando apontamentos…</StatusLine>;
  if (entries === "error") return <ProductionError retry={reload} />;
  if (!entries.length) return <p>Nenhum apontamento registrado.</p>;
  return (
    <table>
      <thead>
        <tr>
          <th>Quando</th>
          <th>Pessoa</th>
          <th>OS</th>
          <th>Peça</th>
          <th>Etapa</th>
          <th>Concluídas</th>
          <th>Perdidas</th>
        </tr>
      </thead>
      <tbody>
        {entries.map((entry) => (
          <tr key={entry.orderId + entry.occurredAt + entry.piece + entry.stage}>
            <td>{formatDateTime(entry.occurredAt, timeZone)}</td>
            <td>{entry.actor}</td>
            <td>{orderNumber(entry.number)}</td>
            <td>{entry.piece}</td>
            <td>{entry.stage}</td>
            <td>{entry.quantity}</td>
            <td>{entry.lost}</td>
          </tr>
        ))}
      </tbody>
    </table>
  );
}

/** Quem apontou o quê no Kanban, do mais recente: só para quem administra os acessos da unidade. */
export function ReportHistory() {
  const [open, setOpen] = useState(false);
  const read = useRead<Entry[]>(useApi(), open ? productionPaths.reports : null);
  const entries = read.value;
  return (
    <details className="report-history" onToggle={(event) => setOpen(event.currentTarget.open)}>
      <summary>Histórico de apontamentos</summary>
      <HistoryBody entries={entries} reload={read.reload} />
    </details>
  );
}
