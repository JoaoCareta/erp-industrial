import React from "react";
import { NumberInput } from "@erp/shared/ui/AmountInput";
import type { Catalog, Kind } from "../domain/catalog";
import { cutCapacity, cuttingMinutesPerKit, cuttingStep } from "../domain/cutting";
import type { Piece } from "../domain/sheet";
import { RouteEditor } from "./RouteEditor";
import type { Per } from "./StepUnit";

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

/**
 * O cálculo do corte a laser, no cartão da etapa de corte (a do setor marcado como de corte a laser ou, sem marca, a que o
 * nome indica): o tempo calculado soma-se aos parâmetros de tempo dela.
 */
function CutFields({ piece, update, per }: Readonly<Pick<Props, "piece" | "update"> & { per: Per }>) {
  const minutes = cuttingMinutesPerKit(piece, cuttingStep(piece.steps) ?? "");
  return (
    <div className="step-cut">
      <span className="step-group-title">Cálculo do corte a laser</span>
      <div className="row pricing-fields">
        {cutFields.map(([key, label]) => (
          <label key={key}>
            {label}
            {key === "piecesPerPlate" ? (
              <input
                type="number"
                min="0"
                step="1"
                value={piece[key] ?? ""}
                onChange={(e) =>
                  update({
                    ...piece,
                    piecesPerCut: undefined,
                    [key]: e.target.value ? Number(e.target.value) : undefined,
                  })
                }
              />
            ) : (
              <NumberInput value={piece[key]} onNumber={(value) => update({ ...piece, [key]: value })} />
            )}
          </label>
        ))}
      </div>
      <p>
        Peças por corte (duas placas): {cutCapacity(piece) ?? "—"}. Tempo calculado do corte:{" "}
        {minutes === undefined ? "—" : minutes.toLocaleString("pt-BR", { maximumFractionDigits: 4 })} min por {per},
        somado aos parâmetros de tempo da etapa.
      </p>
    </div>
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
