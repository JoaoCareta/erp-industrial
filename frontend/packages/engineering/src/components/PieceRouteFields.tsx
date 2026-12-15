import React from "react";
import { NumberInput } from "@erp/shared/ui/AmountInput";
import { IntegerInput } from "@erp/shared/ui/IntegerInput";
import type { Catalog, Kind } from "../domain/catalog";
import { cutCapacity, cuttingMinutesPerKit, cuttingStep } from "../domain/cutting";
import type { Per } from "../domain/cycle";
import { PIECES_PER_PLATE_MAX, type Piece } from "../domain/sheet";
import { RouteEditor } from "./RouteEditor";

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
        {cutFields.map(([key, label]) =>
          key === "piecesPerPlate" ? (
            <IntegerInput
              key={key}
              label={label}
              min={1}
              max={PIECES_PER_PLATE_MAX}
              value={piece[key]}
              onInteger={(value) => update({ ...piece, piecesPerCut: undefined, [key]: value })}
            />
          ) : (
            <label key={key}>
              {label}
              <NumberInput value={piece[key]} onNumber={(value) => update({ ...piece, [key]: value })} />
            </label>
          ),
        )}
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
