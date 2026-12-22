import React, { useState } from "react";
import { INT_MAX } from "@erp/shared/commands/intent";
import { DataTable } from "@erp/shared/ui/DataTable";
import { keyed } from "@erp/shared/ui/keyed";
import { stageName } from "@erp/shared/navigation/routes";
import { cycleStages, validLot, type CyclePiece, type CycleRow, type CycleStage } from "../domain/cyclePlan";

const MINUTES_PER_HOUR = 60;

const format = new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 4 });
const columns = ["Peça", "Peças/ciclo", "Min/ciclo", "Necessidade", "Ciclos", "Min/unidade", "Minutos"];

const cells = ({ piece, time, perCycle, minutesPerCycle, required, cycles, minutes }: CycleRow) => [
  <React.Fragment key="piece">
    {piece.name} <small>{time}</small>
  </React.Fragment>,
  ...[perCycle, minutesPerCycle, required, cycles, (minutesPerCycle * piece.quantity) / perCycle, minutes].map(
    (value) => format.format(value),
  ),
];

function Load({ stage: { step, rows, minutes, outside } }: Readonly<{ stage: CycleStage }>) {
  const title = stageName(step) + " · carga por ciclo da ficha publicada";
  return (
    <>
      <h4>{title}</h4>
      <DataTable
        label={title}
        columns={columns}
        rows={keyed(rows, ({ piece, time }) => piece.name + time).map(({ key, item }) => ({
          id: key,
          cells: cells(item),
        }))}
      />
      <output>
        {format.format(minutes)} min · {Math.floor(minutes / MINUTES_PER_HOUR)} h{" "}
        {format.format(minutes % MINUTES_PER_HOUR)} min
      </output>
      {outside.length > 0 && <p>Sem tempo por ciclo, fora do total: {outside.join(", ")}.</p>}
    </>
  );
}

function CycleLoad({ stages, kits }: Readonly<{ stages: CycleStage[]; kits: number | null }>) {
  if (!stages.length) return <p>Esta ficha não tem tempo por ciclo.</p>;
  if (kits === null) return <p>Informe um lote inteiro positivo.</p>;
  return stages.map((stage) => <Load key={stage.step} stage={stage} />);
}

/** Carga de um lote nas etapas com tempo por ciclo, peça a peça, com os ciclos arredondados para cima. */
export function CyclePlanner({ pieces }: Readonly<{ pieces: CyclePiece[] }>) {
  const [lot, setLot] = useState("1");
  const kits = validLot(lot);
  return (
    <details>
      <summary>Planejamento por ciclo</summary>
      <label>
        Quantidade de unidades{" "}
        <input type="number" min="1" max={INT_MAX} step="1" value={lot} onChange={(e) => setLot(e.target.value)} />
      </label>
      <CycleLoad stages={cycleStages(pieces, kits ?? 0)} kits={kits} />
    </details>
  );
}
