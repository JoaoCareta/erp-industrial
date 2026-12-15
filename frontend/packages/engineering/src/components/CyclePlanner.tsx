import React, { useState } from "react";
import { INT_MAX } from "@erp/shared/commands/intent";
import { keyed } from "@erp/shared/ui/keyed";
import { cycleStages, validLot, type CyclePiece, type CycleRow, type CycleStage } from "../domain/cyclePlan";

const MINUTES_PER_HOUR = 60;

const format = new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 4 });
/** O parâmetro da ficha com vírgula, ou o traço quando falta. */
const shown = (value: number | null | undefined) => (value == null ? "—" : format.format(value));
const columns = [
  "Peça",
  "Espessura (mm)",
  "Peças/placa",
  "Peças/ciclo",
  "Min/ciclo",
  "Necessidade",
  "Ciclos",
  "Min/kit",
  "Minutos",
];

/** A espessura e as peças por placa são do bloco do laser; a linha de um parâmetro do setor não as tem. */
function Row({
  row: { piece, time, perCycle, minutesPerCycle, required, cycles, minutes },
}: Readonly<{ row: CycleRow }>) {
  const block = time === undefined;
  return (
    <tr>
      <th>
        {piece.name}
        {time && <small> · {time}</small>}
      </th>
      <td>{shown(block ? piece.thicknessMm : null)}</td>
      <td>{(block && piece.piecesPerPlate) || "—"}</td>
      <td>{perCycle ?? "—"}</td>
      <td>{shown(minutesPerCycle)}</td>
      <td>{String(required)}</td>
      <td>{cycles?.toString() ?? "—"}</td>
      <td>{shown(minutesPerCycle && perCycle ? (minutesPerCycle * piece.quantity) / perCycle : null)}</td>
      <td>{minutes === null ? "Parâmetros pendentes" : format.format(minutes)}</td>
    </tr>
  );
}

function Load({ stage: { step, rows, minutes } }: Readonly<{ stage: CycleStage }>) {
  return (
    <>
      <div className="industrial-table">
        <table>
          <caption>{step} · carga por ciclo da ficha publicada</caption>
          <thead>
            <tr>
              {columns.map((h) => (
                <th key={h}>{h}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {keyed(rows, ({ piece, time }) => piece.name + (time ?? "")).map(({ key, item }) => (
              <Row key={key} row={item} />
            ))}
          </tbody>
        </table>
      </div>
      <output>
        {minutes !== null
          ? format.format(minutes) +
            " min · " +
            Math.floor(minutes / MINUTES_PER_HOUR) +
            " h " +
            format.format(minutes % MINUTES_PER_HOUR) +
            " min"
          : "Total pendente. Confira os parâmetros de corte de cada peça."}
      </output>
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
        Quantidade de kits{" "}
        <input type="number" min="1" max={INT_MAX} step="1" value={lot} onChange={(e) => setLot(e.target.value)} />
      </label>
      <CycleLoad stages={cycleStages(pieces, kits ?? 0)} kits={kits} />
    </details>
  );
}
