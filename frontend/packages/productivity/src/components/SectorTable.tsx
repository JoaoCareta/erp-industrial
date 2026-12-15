import React from "react";
import { DataTable } from "@erp/shared/ui/DataTable";
import {
  periodNotes,
  sectorCells,
  sectorColumns,
  sectorName,
  sectorNotes,
  type Period,
  type Report,
} from "../domain/productivity";

/** Uma linha por setor, com o que falta nele junto do nome; o que ficou fora da conta do período vem depois da tabela. */
export function SectorTable({ period, report }: Readonly<{ period: Period; report: Report }>) {
  const rows = report.rows.map((row) => ({
    id: row.sectorId ?? "",
    cells: [
      <div key="sector">
        {sectorName(row)}
        {sectorNotes(row).map((note) => (
          <small key={note}>{note}</small>
        ))}
      </div>,
      ...sectorCells(row),
    ],
  }));
  return (
    <>
      {rows.length > 0 ? (
        <DataTable columns={sectorColumns} rows={rows} />
      ) : (
        <p>Nenhum setor com horário, apontamento ou parada no período.</p>
      )}
      {periodNotes(period, report).map((note) => (
        <p key={note}>{note}</p>
      ))}
    </>
  );
}
