import React, { useState } from "react";
import { INT_MAX } from "@erp/shared/commands/intent";
import { laserRows, totalMinutes, validLot, type LaserPiece, type LaserRow } from "../domain/laserPlan";

const MINUTES_PER_HOUR = 60;

const format = new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 4 });
/** O parâmetro da ficha com vírgula, ou o traço quando falta. */
const shown = (value: number | null | undefined) => (value == null ? "—" : format.format(value));
const columns = [
  "Peça",
  "Espessura (mm)",
  "Peças/placa",
  "Peças/corte",
  "Min/corte",
  "Necessidade",
  "Cortes",
  "Min/kit",
  "Minutos",
];

function Row({ row: { piece, perCut, required, cuts, minutes } }: Readonly<{ row: LaserRow }>) {
  const perKit = piece.minutesPerCut && perCut ? format.format((piece.minutesPerCut * piece.quantity) / perCut) : "—";
  return (
    <tr>
      <th>{piece.name}</th>
      <td>{shown(piece.thicknessMm)}</td>
      <td>{piece.piecesPerPlate ?? "—"}</td>
      <td>{perCut ?? "—"}</td>
      <td>{shown(piece.minutesPerCut)}</td>
      <td>{String(required)}</td>
      <td>{cuts?.toString() ?? "—"}</td>
      <td>{perKit}</td>
      <td>{minutes === null ? "Parâmetros pendentes" : format.format(minutes)}</td>
    </tr>
  );
}

function Load({ rows }: Readonly<{ rows: LaserRow[] }>) {
  const minutes = totalMinutes(rows);
  return (
    <>
      <div className="industrial-table">
        <table>
          <caption>Carga por peça da ficha publicada</caption>
          <thead>
            <tr>
              {columns.map((h) => (
                <th key={h}>{h}</th>
              ))}
            </tr>
          </thead>
          <tbody>
            {rows.map((row) => (
              <Row key={row.piece.name} row={row} />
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

function LaserLoad({ rows, kits }: Readonly<{ rows: LaserRow[]; kits: number | null }>) {
  if (!rows.length) return <p>Esta ficha não contém operações de corte.</p>;
  return kits === null ? <p>Informe um lote inteiro positivo.</p> : <Load rows={rows} />;
}

/** Carga do laser para um lote, peça a peça, com os cortes arredondados para cima. */
export function LaserPlanner({ pieces }: Readonly<{ pieces: LaserPiece[] }>) {
  const [lot, setLot] = useState("1");
  const kits = validLot(lot);
  const rows = laserRows(pieces, kits ?? 0);
  return (
    <details>
      <summary>Planejamento laser</summary>
      <label>
        Quantidade de kits{" "}
        <input type="number" min="1" max={INT_MAX} step="1" value={lot} onChange={(e) => setLot(e.target.value)} />
      </label>
      <LaserLoad rows={rows} kits={kits} />
    </details>
  );
}
