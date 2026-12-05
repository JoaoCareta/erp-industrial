import React from "react";
import { cutCapacity, cuttingMinutesPerKit } from "../domain/cutting";
import { withSteps, type Piece } from "../domain/sheet";
import { RouteEditor } from "./RouteEditor";

const cutFields = [
  ["thicknessMm", "Espessura (mm)"],
  ["piecesPerPlate", "Peças por placa"],
  ["minutesPerCut", "Minutos por corte"],
] as const;

export function PieceRouteFields({ piece, update }: Readonly<{ piece: Piece; update: (piece: Piece) => void }>) {
  return (
    <>
      <RouteEditor steps={piece.steps} update={(steps) => update(withSteps(piece, steps))} />
      {[...new Set(piece.steps)].map((step) => {
        const derived = cuttingMinutesPerKit(piece, step);
        return (
          <label key={step}>
            Minutos por kit em {step}
            <input
              type="number"
              min="0"
              step="any"
              value={derived ?? piece.stageMinutes?.[step] ?? ""}
              readOnly={derived !== undefined}
              placeholder="0"
              onChange={(e) =>
                update({ ...piece, stageMinutes: { ...piece.stageMinutes, [step]: Number(e.target.value) } })
              }
            />
          </label>
        );
      })}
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
        <p>Peças por corte (duas placas): {cutCapacity(piece) ?? "—"}. O tempo do corte é calculado pelo rendimento.</p>
      </details>
    </>
  );
}
