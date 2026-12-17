import React, { useState } from "react";
import type { components } from "@erp/shared/api/schema";
import { formatDateTime } from "@erp/shared/format/dates";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { productionPaths } from "../api";
import { excessNote, lostAmount } from "../domain/excess";
import { orderNumber } from "../domain/execution";
import { workedColumn } from "../domain/starts";
import { ProductionError } from "./common";
import { WorkedCorrection } from "./WorkedCorrection";
import { StatusLine } from "@erp/shared/ui/StatusLine";

type Entry = components["schemas"]["StageReportEntry"];

/** A tabela, a consulta em andamento, a falha com nova tentativa ou o aviso de histórico vazio. */
function HistoryBody({
  entries,
  reload,
  refresh,
}: Readonly<{ entries: Entry[] | "error" | null; reload: () => void; refresh: () => void }>) {
  const timeZone = useTimeZone();
  if (entries === null) return <StatusLine>Consultando apontamentos…</StatusLine>;
  if (entries === "error") return <ProductionError retry={reload} />;
  if (!entries.length) return <p>Nenhum apontamento registrado.</p>;
  return (
    <div className="table-scroll">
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
            <th>Situação</th>
            <th>Tempo</th>
          </tr>
        </thead>
        <tbody>
          {entries.map((entry) => (
            <tr key={entry.requestId}>
              <td>{formatDateTime(entry.occurredAt, timeZone)}</td>
              <td>{entry.actor}</td>
              <td>{orderNumber(entry.number)}</td>
              <td>{entry.piece}</td>
              <td>{entry.stage}</td>
              <td>{entry.quantity + excessNote(entry)}</td>
              <td>{lostAmount(entry)}</td>
              <td>{entry.reversed ? "Estornado" : ""}</td>
              <td>
                <div className="worked-cell">
                  <span>{workedColumn(entry)}</span>
                  {!entry.reversed && <WorkedCorrection entry={entry} saved={refresh} />}
                </div>
              </td>
            </tr>
          ))}
        </tbody>
      </table>
    </div>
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
      <HistoryBody entries={entries} reload={read.reload} refresh={read.refresh} />
    </details>
  );
}
