import React from "react";
import { SHEET_QUANTITY_DIGITS } from "@erp/shared/domain/decimal";
import { moneyText } from "@erp/shared/format/money";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { IntegerInput } from "@erp/shared/ui/IntegerInput";
import { ItemSearch } from "@erp/shared/ui/ItemSearch";
import type { Catalog, Kind } from "../domain/catalog";
import {
  blankMaterial,
  blankPiece,
  isPiece,
  isRouted,
  lineRoute,
  PIECES_PER_KIT_MAX,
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
      <IntegerInput
        label="Quantidade por kit"
        min={1}
        max={PIECES_PER_KIT_MAX}
        required
        value={item.quantity || undefined}
        onInteger={(quantity) => replace({ ...item, quantity: quantity ?? 0 })}
      />
    );
  return (
    <label>
      Quantidade por kit{" "}
      <AmountInput
        required
        places={SHEET_QUANTITY_DIGITS}
        value={moneyText(item.quantity, SHEET_QUANTITY_DIGITS)}
        onValue={(quantity) => replace({ ...item, quantity })}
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
          <>
            <p>Os tempos desta linha são por kit: se mudar a quantidade por kit, confira-os.</p>
            <PieceRouteFields
              piece={item}
              update={(next) => replace(lineRoute(next))}
              all={all}
              onCatalog={onCatalog}
            />
          </>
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
