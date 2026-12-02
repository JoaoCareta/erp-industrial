import React, { useState } from "react";
import { laserRows, totalMinutes, validLot, type LaserPiece, type LaserRow } from "../domain/laserPlan";

const format = new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 4 });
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

function Row({ row: { piece, perCut, required, cuts, minutes } }: { row: LaserRow }) {
  const perKit = piece.minutesPerCut && perCut ? format.format((piece.minutesPerCut * piece.quantity) / perCut) : "—";
  return (
    <tr>
      <th>{piece.name}</th>
      <td>{piece.thicknessMm ?? "—"}</td>
      <td>{piece.piecesPerPlate ?? "—"}</td>
      <td>{perCut ?? "—"}</td>
      <td>{piece.minutesPerCut ?? "—"}</td>
      <td>{String(required)}</td>
      <td>{cuts?.toString() ?? "—"}</td>
      <td>{perKit}</td>
      <td>{minutes === null ? "Parâmetros pendentes" : format.format(minutes)}</td>
    </tr>
  );
}

function Load({ rows }: { rows: LaserRow[] }) {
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
            {rows.map((row, i) => (
              <Row key={i} row={row} />
            ))}
          </tbody>
        </table>
      </div>
      <output>
        {minutes !== null
          ? format.format(minutes) + " min · " + Math.floor(minutes / 60) + " h " + format.format(minutes % 60) + " min"
          : "Total pendente. Confira os parâmetros de corte de cada peça."}
      </output>
    </>
  );
}

/** Carga do laser para um lote, peça a peça, com os cortes arredondados para cima. */
export function LaserPlanner({ pieces }: { pieces: LaserPiece[] }) {
  const [lot, setLot] = useState("1");
  const kits = validLot(lot);
  const rows = laserRows(pieces, kits ?? 0);
  return (
    <details>
      <summary>Planejamento laser</summary>
      <label>
        Quantidade de kits
        <input type="number" min="1" max="2147483647" step="1" value={lot} onChange={(e) => setLot(e.target.value)} />
      </label>
      {!rows.length ? (
        <p>Esta ficha não contém operações de corte.</p>
      ) : kits !== null ? (
        <Load rows={rows} />
      ) : (
        <p>Informe um lote inteiro positivo.</p>
      )}
    </details>
  );
}
