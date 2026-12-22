import React, { useState } from "react";
import type { components } from "@erp/shared/api/schema";
import { formatDateTime } from "@erp/shared/format/dates";
import { useRead } from "@erp/shared/reads/useRead";
import { stageName } from "@erp/shared/navigation/routes";
import { useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { DataTable, type TableColumn } from "@erp/shared/ui/DataTable";
import { productionPaths } from "../api";
import { excessNote, lostAmount } from "../domain/excess";
import { orderNumber } from "../domain/execution";
import { workedColumn } from "../domain/starts";
import { ProductionError } from "./common";
import { WorkedCorrection } from "./WorkedCorrection";
import { StatusLine } from "@erp/shared/ui/StatusLine";

type Entry = components["schemas"]["StageReportEntry"];

const columns: TableColumn[] = [
  "Quando",
  { label: "Pessoa", text: true },
  { label: "OS", text: true },
  { label: "Peça", text: true },
  { label: "Etapa", text: true },
  "Concluídas",
  "Perdidas",
  { label: "Tempo", text: true },
];

/** A tabela, a consulta em andamento, a falha com nova tentativa ou o aviso de histórico vazio. */
function HistoryBody({
  entries,
  reload,
  refresh,
}: Readonly<{ entries: Entry[] | "error" | null; reload: () => void; refresh: () => void }>) {
  const timeZone = useTimeZone();
  if (entries === null) return <StatusLine>Consultando apontamentos…</StatusLine>;
  if (entries === "error") return <ProductionError retry={reload} part="os apontamentos" />;
  if (!entries.length) return <p>Nenhum apontamento registrado.</p>;
  return (
    <DataTable
      label="Histórico de apontamentos"
      columns={columns}
      rows={entries.map((entry) => ({
        id: entry.requestId,
        voided: entry.reversed,
        cells: [
          formatDateTime(entry.occurredAt, timeZone),
          entry.actor,
          orderNumber(entry.number),
          entry.piece,
          stageName(entry.stage),
          entry.quantity + excessNote(entry),
          lostAmount(entry),
          <div key="time" className="worked-cell">
            <span>{workedColumn(entry)}</span>
            {entry.reversed ? <strong>Estornado</strong> : <WorkedCorrection entry={entry} saved={refresh} />}
          </div>,
        ],
      }))}
    />
  );
}

/** Quem apontou o quê no Kanban, do mais recente: só para quem administra os acessos da unidade. */
export function ReportHistory() {
  const [open, setOpen] = useState(false);
  const read = useRead<Entry[]>(useApi(), open ? productionPaths.reports : null);
  const entries = read.value;
  return (
    <details className="report-history action-disclosure" onToggle={(event) => setOpen(event.currentTarget.open)}>
      <summary>Histórico de apontamentos</summary>
      <HistoryBody entries={entries} reload={read.reload} refresh={read.refresh} />
    </details>
  );
}
