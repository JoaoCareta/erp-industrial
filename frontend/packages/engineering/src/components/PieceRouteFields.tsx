import React from "react";
import type { Catalog, Kind } from "../domain/catalog";
import { cutCapacity, cuttingMinutesPerKit, cuttingStep } from "../domain/cutting";
import type { Piece } from "../domain/sheet";
import { RouteEditor } from "./RouteEditor";

type Props = { piece: Piece; update: (piece: Piece) => void; all: Catalog; onCatalog: (kind: Kind) => void };

const cutFields = [
  ["thicknessMm", "Espessura (mm)"],
  ["piecesPerPlate", "Peças por placa"],
  ["minutesPerCut", "Minutos por corte"],
] as const;

/** Campos de corte, no cartão da etapa de corte: o tempo calculado soma-se aos parâmetros de tempo dela. */
function CutFields({ piece, update }: Readonly<Pick<Props, "piece" | "update">>) {
  const minutes = cuttingMinutesPerKit(piece, cuttingStep(piece.steps) ?? "");
  return (
    <details>
      <summary>Parâmetros de corte</summary>
      {cutFields.map(([key, label]) => (
        <label key={key}>
          {label}
          <input
            type="number"
            min="0"
            step={key === "piecesPerPlate" ? 1 : "any"}
            value={piece[key] ?? ""}
            onChange={(e) =>
              update({
                ...piece,
                ...(key === "piecesPerPlate" ? { piecesPerCut: undefined } : {}),
                [key]: e.target.value ? Number(e.target.value) : undefined,
              })
            }
          />
        </label>
      ))}
      <p>
        Peças por corte (duas placas): {cutCapacity(piece) ?? "—"}. Tempo calculado do corte:{" "}
        {minutes === undefined ? "—" : minutes.toLocaleString("pt-BR", { maximumFractionDigits: 4 })} min por kit,
        somado aos parâmetros de tempo da etapa.
      </p>
    </details>
  );
}

export function PieceRouteFields({ piece, update, all, onCatalog }: Readonly<Props>) {
  return (
    <RouteEditor
      title="Etapas da peça"
      steps={piece.steps}
      update={(steps) => update({ ...piece, steps })}
      all={all}
      onCatalog={onCatalog}
      extra={(step) => step.name === cuttingStep(piece.steps) && <CutFields piece={piece} update={update} />}
    />
  );
}
