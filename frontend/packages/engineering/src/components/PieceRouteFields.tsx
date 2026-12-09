import React from "react";
import { TYPED_STEP } from "@erp/shared/domain/decimal";
import type { Catalog, Kind } from "../domain/catalog";
import { cutCapacity, cuttingMinutesPerKit, cuttingStep } from "../domain/cutting";
import type { Piece } from "../domain/sheet";
import { RouteEditor } from "./RouteEditor";
import type { Per } from "./StepParameters";

type Props = {
  piece: Piece;
  update: (piece: Piece) => void;
  all: Catalog;
  onCatalog: (kind: Kind) => void;
  per?: "kit" | "peça";
};

const cutFields = [
  ["thicknessMm", "Espessura (mm)"],
  ["piecesPerPlate", "Peças por placa"],
  ["minutesPerCut", "Minutos por corte"],
] as const;

/** Campos de corte, no cartão da etapa de corte: o tempo calculado soma-se aos parâmetros de tempo dela. */
function CutFields({ piece, update, per }: Readonly<Pick<Props, "piece" | "update"> & { per: Per }>) {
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
            step={key === "piecesPerPlate" ? 1 : TYPED_STEP}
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
        {minutes === undefined ? "—" : minutes.toLocaleString("pt-BR", { maximumFractionDigits: 4 })} min por {per},
        somado aos parâmetros de tempo da etapa.
      </p>
    </details>
  );
}

/**
 * Roteiro de uma peça, com o tempo por kit da ficha do produto ou por peça da ficha da peça ([per]). A ficha da peça não tem
 * material na etapa: o insumo marca em que etapa é consumido.
 */
export function PieceRouteFields({ piece, update, all, onCatalog, per = "kit" }: Readonly<Props>) {
  return (
    <RouteEditor
      steps={piece.steps}
      update={(steps) => update({ ...piece, steps })}
      all={all}
      onCatalog={onCatalog}
      per={per}
      materials={per === "kit"}
      extra={{ step: cuttingStep(piece.steps), node: <CutFields piece={piece} update={update} per={per} /> }}
    />
  );
}
