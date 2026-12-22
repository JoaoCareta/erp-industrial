import React from "react";
import { byDate, usePagedRead } from "@erp/shared/reads/usePagedRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { DataTable } from "@erp/shared/ui/DataTable";
import { ReadError } from "@erp/shared/ui/ReadError";
import { Loading } from "@erp/shared/ui/Loading";
import { productivityPaths, reverseMaintenance } from "../api";
import { historyCells, historyColumns, reversalText, serviceName, type Maintenance } from "../domain/machines";
import type { Period } from "../domain/productivity";
import { ConfirmedAction } from "./ConfirmedAction";
import { useOutcome } from "./useOutcome";

function Reversal({ entry, changed }: Readonly<{ entry: Maintenance; changed: () => void }>) {
  const api = useApi();
  if (entry.reversed) return "Estornada";
  if (!entry.canReverse) return "—";
  return (
    <ConfirmedAction
      label="Estornar"
      of={serviceName(entry) + " de " + entry.machine}
      title="Estornar manutenção?"
      confirm="Estornar manutenção"
      cancel="Manter manutenção"
      act={() => reverseMaintenance(api, entry.id)}
      done={changed}
    >
      {reversalText(entry)}
    </ConfirmedAction>
  );
}

type Props = { period: Period; revision: number; changed: () => void };

function Entries({ items, changed }: Readonly<{ items: Maintenance[]; changed: () => void }>) {
  if (items.length === 0) return <p>Nenhuma manutenção registrada no período.</p>;
  const people = items.some((entry) => entry.actorName);
  const rows = items.map((entry) => ({
    id: entry.id,
    cells: [...historyCells(entry, people), <Reversal key="reversal" entry={entry} changed={changed} />],
  }));
  return <DataTable columns={historyColumns(people)} rows={rows} />;
}

/** O que foi feito nas máquinas no período da tela, da mais recente para a mais antiga. */
export function MaintenanceHistory({ period, revision, changed }: Readonly<Props>) {
  const { title, announce, line } = useOutcome();
  const reversed = () => {
    announce("Manutenção estornada.");
    changed();
  };
  const history = usePagedRead<Maintenance>(useApi(), productivityPaths.maintenance(period), revision, byDate);
  if (history.items === "error")
    return <ReadError retry={history.reload} message="Não foi possível carregar as manutenções do período." />;
  return (
    <div className="productivity-list">
      <h2 ref={title} tabIndex={-1}>
        Manutenções do período
      </h2>
      {line}
      {history.items ? (
        <Entries items={history.items} changed={reversed} />
      ) : (
        <Loading>Consultando manutenções…</Loading>
      )}
      {history.nav}
    </div>
  );
}
