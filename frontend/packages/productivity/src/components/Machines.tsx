import React from "react";
import { DataTable } from "@erp/shared/ui/DataTable";
import { ReadError } from "@erp/shared/ui/ReadError";
import { Loading } from "@erp/shared/ui/Loading";
import {
  machineSector,
  situation,
  upkeepCells,
  upkeepColumns,
  upkeepRows,
  type Machine,
  type MachineBoard,
  type Preventive,
} from "../domain/machines";
import { MachineForm } from "./MachineForm";
import { RecordMaintenance } from "./RecordMaintenance";

function Situation({ preventive }: Readonly<{ preventive: Preventive | null }>) {
  if (!preventive) return "—";
  return <span className={preventive.dueIn < 0 ? "is-short" : undefined}>{situation(preventive.dueIn)}</span>;
}

function UpkeepTable({ machines }: Readonly<{ machines: Machine[] }>) {
  const rows = upkeepRows(machines).map(({ machine, preventive }) => ({
    id: preventive?.id ?? machine.id,
    cells: [
      machine.name,
      machineSector(machine),
      ...upkeepCells(preventive),
      <Situation key="situation" preventive={preventive} />,
    ],
  }));
  return <DataTable columns={upkeepColumns} rows={rows} />;
}

type Props = { board: MachineBoard | "error" | null; reload: () => void; changed: () => void };

/** As preventivas de cada máquina, as vencidas primeiro, e as ações que o servidor diz que a pessoa tem em cada uma. */
export function Machines({ board, reload, changed }: Readonly<Props>) {
  if (board === "error") return <ReadError retry={reload} message="Não foi possível carregar as máquinas." />;
  if (!board) return <Loading>Consultando máquinas…</Loading>;
  const { machines, sectors, today } = board;
  const maintained = machines.filter((m) => m.canMaintain);
  return (
    <>
      <h2>Máquinas e preventivas</h2>
      <div className="productivity-actions">
        {maintained.length > 0 && <RecordMaintenance machines={maintained} today={today} changed={changed} />}
        {sectors.length > 0 && (
          <MachineForm machines={machines.filter((m) => m.canEdit)} sectors={sectors} changed={changed} />
        )}
      </div>
      {machines.length > 0 ? <UpkeepTable machines={machines} /> : <p>Nenhuma máquina cadastrada.</p>}
    </>
  );
}
