import React from "react";
import { cutCapacity, cuttingMinutesPerKit } from "../domain/cutting";
import { withSteps, type Piece } from "../domain/sheet";
import { RouteEditor } from "./RouteEditor";

const cutFields = [
  ["thicknessMm", "Espessura (mm)"],
  ["piecesPerPlate", "Peças por placa"],
  ["minutesPerCut", "Minutos por corte"],
] as const;

type Props = { piece: Piece; update: (piece: Piece) => void; per?: "kit" | "peça" };

/** Roteiro de uma peça, com os minutos de cada etapa por kit da ficha do produto ou por peça da ficha da peça ([per]). */
export function PieceRouteFields({ piece, update, per = "kit" }: Readonly<Props>) {
  return (
    <>
      <RouteEditor steps={piece.steps} update={(steps) => update(withSteps(piece, steps))} />
      {[...new Set(piece.steps)].map((step) => {
        const derived = cuttingMinutesPerKit(piece, step);
        return (
          <label key={step}>
            Minutos por {per} em {step}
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
