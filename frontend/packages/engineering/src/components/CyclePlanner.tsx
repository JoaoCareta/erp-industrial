import React, { useId, useState } from "react";
import { INT_MAX } from "@erp/shared/commands/intent";
import { keyed } from "@erp/shared/ui/keyed";
import { cycleStages, validLot, type CyclePiece, type CycleRow, type CycleStage } from "../domain/cyclePlan";

const MINUTES_PER_HOUR = 60;

const format = new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 4 });
const columns = ["Peça", "Peças/ciclo", "Min/ciclo", "Necessidade", "Ciclos", "Min/unidade", "Minutos"];

function Row({
  row: { piece, time, perCycle, minutesPerCycle, required, cycles, minutes },
}: Readonly<{ row: CycleRow }>) {
  return (
    <tr>
      <th>
        {piece.name}
        <small> · {time}</small>
      </th>
      <td>{format.format(perCycle)}</td>
      <td>{format.format(minutesPerCycle)}</td>
      <td>{format.format(required)}</td>
      <td>{format.format(cycles)}</td>
      <td>{format.format((minutesPerCycle * piece.quantity) / perCycle)}</td>
      <td>{format.format(minutes)}</td>
    </tr>
  );
}

function Load({ stage: { step, rows, minutes, outside } }: Readonly<{ stage: CycleStage }>) {
  // O título fica fora da caixa que rola, para quebrar linha no celular.
  const title = useId();
  return (
    <>
      <h4 id={title}>{step} · carga por ciclo da ficha publicada</h4>
      <div className="industrial-table">
        <table aria-labelledby={title}>
          <thead>
            <tr>
              {columns.map((h) => (
                <th key={h}>{h}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {keyed(rows, ({ piece, time }) => piece.name + time).map(({ key, item }) => (
              <Row key={key} row={item} />
            ))}
          </tbody>
        </table>
      </div>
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
