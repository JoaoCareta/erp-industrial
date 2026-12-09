import React from "react";
import { TYPED_STEP } from "@erp/shared/domain/decimal";
import { ItemSearch } from "@erp/shared/ui/ItemSearch";
import type { Catalog, Kind } from "../domain/catalog";
import {
  blankMaterial,
  blankPiece,
  isPiece,
  isRouted,
  lineRoute,
  type MaterialLine,
  type Piece,
} from "../domain/sheet";
import "../engineering.css";
import { PieceRouteFields } from "./PieceRouteFields";

type Props = {
  item: Piece | MaterialLine;
  legend: string;
  all: Catalog;
  focus: (select: HTMLSelectElement | null) => void;
  replace: (item: Piece | MaterialLine) => void;
  remove: () => void;
  onCatalog: (kind: Kind) => void;
};

function QuantityInput({ item, replace }: Readonly<Pick<Props, "item" | "replace">>) {
  if (isPiece(item))
    return (
      <label>
        Quantidade por kit{" "}
        <input
          type="number"
          min={1}
          step={1}
          required
          value={item.quantity}
          onChange={(e) => replace({ ...item, quantity: Number(e.target.value) })}
        />
      </label>
    );
  return (
    <label>
      Quantidade por kit{" "}
      <input
        type="number"
        min={TYPED_STEP}
        step={TYPED_STEP}
        required
        value={item.quantity}
        onChange={(e) => replace({ ...item, quantity: e.target.value })}
      />
    </label>
  );
}

/**
 * Uma linha da composição: a peça com a quantidade por kit, que segue a ficha publicada dela, ou o item direto (matéria-prima
 * ou subproduto) com quantidade decimal. A linha do formato antigo mantém o roteiro e o corte até perder as etapas.
 */
export function SheetLineFields({ item, legend, all, focus, replace, remove, onCatalog }: Readonly<Props>) {
  const piece = isPiece(item);
  return (
    <fieldset>
      <legend>{legend}</legend>
      <label>
        Tipo de item{" "}
        <select
          value={piece ? "part" : "material"}
          ref={focus}
          onChange={(e) => replace(e.target.value === "part" ? blankPiece() : blankMaterial())}
        >
          <option value="part">Peça</option>
          <option value="material">Item direto</option>
        </select>
      </label>
      <ItemSearch
        key={piece ? "part:" + item.partId : "material:" + item.materialId}
        label={piece ? "Peça do kit" : "Item direto"}
        items={piece ? all.part : all.material}
        id={piece ? item.partId : item.materialId}
        choose={(id) =>
          replace(
            piece
              ? { ...item, partId: id }
              : { ...item, materialId: id, unitId: all.material.find((m) => m.id === id)?.value.unitId || "" },
          )
        }
        create={{
          label: piece ? "Cadastrar peça" : "Cadastrar matéria-prima",
          open: () => onCatalog(piece ? "part" : "material"),
        }}
      />
      <QuantityInput item={item} replace={replace} />
      {piece ? (
        isRouted(item) && (
          <PieceRouteFields piece={item} update={(next) => replace(lineRoute(next))} all={all} onCatalog={onCatalog} />
        )
      ) : (
        <span className="sheet-line-unit">{all.unit.find((u) => u.id === item.unitId)?.value.code}</span>
      )}
      <button type="button" className="sheet-line-remove" onClick={remove}>
        {piece ? "Remover peça" : "Remover item direto"}
      </button>
    </fieldset>
  );
}
