import React from "react";
import type { Catalog, Kind } from "../domain/catalog";
import type { Piece } from "../domain/sheet";
import { RouteEditor } from "./RouteEditor";

type Props = {
  piece: Piece;
  update: (piece: Piece) => void;
  all: Catalog;
  onCatalog: (kind: Kind) => void;
  per?: "kit" | "peça";
};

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
    />
  );
}
