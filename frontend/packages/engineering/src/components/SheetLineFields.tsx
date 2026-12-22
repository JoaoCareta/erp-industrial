import React, { useRef } from "react";
import { SHEET_QUANTITY_DIGITS } from "@erp/shared/domain/decimal";
import { moneyText } from "@erp/shared/format/money";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { IntegerInput } from "@erp/shared/ui/IntegerInput";
import { ItemSearch } from "@erp/shared/ui/ItemSearch";
import type { Catalog, Kind } from "../domain/catalog";
import {
  blankBundled,
  blankMaterial,
  blankPiece,
  isBundled,
  isPiece,
  isRouted,
  lineRoute,
  PIECES_PER_KIT_MAX,
  type BundledProduct,
  type MaterialLine,
  type Piece,
  type SheetItem,
} from "../domain/sheet";
import { withKitQuantity } from "../domain/legacyCut";
import "../engineering.css";
import { PieceRouteFields } from "./PieceRouteFields";
import { Refusable } from "./Refusable";
import { RemoveLine } from "./SheetLine";

type Props = {
  item: SheetItem;
  legend: string;
  all: Catalog;
  focus: (select: HTMLSelectElement | null) => void;
  replace: (item: SheetItem) => void;
  remove: () => void;
  onCatalog: (kind: Kind) => void;
};

function QuantityInput({ item, replace }: Readonly<Pick<Props, "item" | "replace">>) {
  if (isBundled(item) || isPiece(item))
    return (
      <IntegerInput
        label="Quantidade por unidade"
        min={1}
        max={PIECES_PER_KIT_MAX}
        required
        value={item.quantity || undefined}
        onInteger={(quantity) => replace({ ...item, quantity: quantity ?? 0 })}
      />
    );
  return (
    <label>
      Quantidade por unidade{" "}
      <AmountInput
        required
        places={SHEET_QUANTITY_DIGITS}
        value={moneyText(item.quantity, SHEET_QUANTITY_DIGITS)}
        onValue={(quantity) => replace({ ...item, quantity })}
      />
    </label>
  );
}

/** O tipo da linha: peça (ou produto, na ficha do kit) e item direto; trocar o tipo limpa a linha. */
function TypeSelect({
  item,
  bundle,
  focus,
  replace,
}: Readonly<Pick<Props, "item" | "focus" | "replace"> & { bundle?: boolean }>) {
  const first = bundle ? "product" : "part";
  return (
    <label>
      Tipo de item{" "}
      <select
        value={"materialId" in item ? "material" : first}
        ref={focus}
        onChange={(e) => {
          if (e.target.value === "material") replace(blankMaterial());
          else replace(bundle ? blankBundled() : blankPiece());
        }}
      >
        <option value={first}>{bundle ? "Produto" : "Peça"}</option>
        <option value="material">Item direto</option>
      </select>
    </label>
  );
}

/** A linha do produto acabado na ficha do kit de produtos (ADR 0028): o produto, que não é kit, e as unidades dele por unidade. */
function BundledFields({
  item,
  legend,
  all,
  focus,
  replace,
  remove,
  onCatalog,
}: Readonly<Props & { item: BundledProduct }>) {
  return (
    <fieldset className="sheet-line item-line">
      <legend>{legend}</legend>
      <TypeSelect item={item} bundle focus={focus} replace={replace} />
      <Refusable missing="Escolha o produto na lista.">
        <ItemSearch
          key={"product:" + item.productId}
          label="Produto do kit"
          items={all.product.filter((p) => !p.value.isBundle)}
          id={item.productId}
          choose={(id) => replace({ ...item, productId: id })}
          create={{ label: "Cadastrar produto", open: () => onCatalog("product") }}
        />
      </Refusable>
      <Refusable missing="Informe a quantidade.">
        <QuantityInput item={item} replace={replace} />
      </Refusable>
      <RemoveLine what="produto" legend={legend} blank={!item.productId} remove={remove} />
    </fieldset>
  );
}

/**
 * Uma linha da composição: a peça com a quantidade por unidade, que segue a ficha publicada dela, ou o item direto
 * (matéria-prima ou subproduto) com quantidade decimal. A linha do formato antigo mantém o roteiro e o corte até perder
 * as etapas.
 */
export function SheetLineFields(props: Readonly<Props & { bundle?: boolean }>) {
  const { item, bundle, ...rest } = props;
  if (isBundled(item)) return <BundledFields {...rest} item={item} />;
  return <PieceOrMaterial {...rest} item={item} bundle={bundle} />;
}

function PieceOrMaterial(props: Readonly<Props & { item: Piece | MaterialLine; bundle?: boolean }>) {
  const { item, legend, all, focus, replace, remove, onCatalog, bundle } = props;
  const piece = isPiece(item);
  // A linha antiga antes de mexer na quantidade: cada tecla refaz os ciclos a partir dela, sem acumular a conta.
  const origin = useRef<Piece | null>(null);
  const requantify = (next: SheetItem) => {
    if (!isPiece(item) || !isPiece(next) || !isRouted(item)) return replace(next);
    const { steps, quantity } = (origin.current ??= item);
    replace({ ...next, steps: withKitQuantity(steps, quantity, next.quantity) });
  };
  const reroute = (next: Piece) => {
    origin.current = null;
    replace(lineRoute(next));
  };
  return (
    <fieldset className="sheet-line item-line">
      <legend>{legend}</legend>
      <TypeSelect item={item} bundle={bundle} focus={focus} replace={replace} />
      <Refusable missing={piece ? "Escolha a peça na lista." : "Escolha o item na lista."}>
        <ItemSearch
          key={piece ? "part:" + item.partId : "material:" + item.materialId}
          label={piece ? "Peça do produto" : "Item direto"}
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
      </Refusable>
      <Refusable missing="Informe a quantidade.">
        <QuantityInput item={item} replace={requantify} />
      </Refusable>
      {piece ? (
        isRouted(item) && (
          <>
            <p>
              Ao mudar a quantidade por unidade, o tempo “a cada” se refaz; os outros tempos são por unidade:
              confira-os.
            </p>
            <PieceRouteFields piece={item} update={reroute} all={all} onCatalog={onCatalog} />
          </>
        )
      ) : (
        <span className="sheet-line-unit">{all.unit.find((u) => u.id === item.unitId)?.value.code}</span>
      )}
      <RemoveLine
        what={piece ? "peça" : "item direto"}
        legend={legend}
        blank={!(piece ? item.partId : item.materialId)}
        remove={remove}
      />
    </fieldset>
  );
}
