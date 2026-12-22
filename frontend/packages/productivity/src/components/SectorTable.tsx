import React from "react";
import { counted } from "@erp/shared/domain/plural";
import { useAllowed, useNavigate } from "@erp/shared/session/PlantSession";
import { DataTable } from "@erp/shared/ui/DataTable";
import {
  periodNotes,
  sectorCells,
  sectorColumns,
  sectorName,
  sectorNotes,
  withoutSchedule,
  type Period,
  type Report,
} from "../domain/productivity";

/** Um aviso só para os setores sem horário, com o caminho para cadastrá-lo a quem abre as Permissões. */
function ScheduleNotice({ count }: Readonly<{ count: number }>) {
  const navigate = useNavigate();
  const canOpen = useAllowed("access.operations", "access.operations");
  if (count === 0) return null;
  return (
    <p className="productivity-notice">
      <span>
        {counted(count, "setor", "setores")} sem horário: sem ele não há horas nem produtividade.
        {!canOpen && " O horário fica em Permissões › Equipes e setores."}
      </span>
      {canOpen && (
        <button type="button" onClick={() => navigate({ page: "access", tab: "teams" })}>
          Cadastrar horários
        </button>
      )}
    </p>
  );
}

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
      <ScheduleNotice count={withoutSchedule(report.rows)} />
      {rows.length > 0 ? (
        <DataTable columns={sectorColumns} rows={rows} />
      ) : (
        <p>Nenhum setor com horário, apontamento ou parada no período.</p>
      )}
      {periodNotes(period, report).map((note) => (
        <p key={note} className="shift-note">
          {note}
        </p>
      ))}
    </>
  );
}
