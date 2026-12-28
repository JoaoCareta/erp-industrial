import React, { useRef } from "react";
import { itemAt } from "@erp/shared/domain/itemAt";
import type { Catalog, Kind } from "../domain/catalog";
import { blankBundled, blankPiece, isBundled, isPiece, type EditableSheet, type SheetItem } from "../domain/sheet";
import { RouteEditor } from "./RouteEditor";
import { SheetForm } from "./SheetForm";
import { LinesHead } from "./SheetLine";
import { SheetLineFields } from "./SheetLineFields";
import type { Outcome } from "./useRun";

type Props = {
  sheet: EditableSheet;
  all: Catalog;
  canPublish: boolean;
  change: (sheet: EditableSheet) => void;
  submit: (publish: boolean) => void;
  cancel: () => void;
  onCatalog: (kind: Kind) => void;
  /** A confirmação ou a recusa do último envio, abaixo dos botões. */
  saved: Outcome;
  /** A ficha do kit de produtos (ADR 0028): produtos acabados no lugar das peças e o roteiro do kit. */
  bundle?: boolean;
};

/** Legendas numeradas por tipo: "Peça 1", "Produto 1", "Item direto 1", na ordem da composição. */
function legends(sheet: EditableSheet): string[] {
  const counts = { Peça: 0, Produto: 0, "Item direto": 0 };
  return sheet.lines.map(({ item }) => {
    let kind: keyof typeof counts = "Item direto";
    if (isPiece(item)) kind = "Peça";
    else if (isBundled(item)) kind = "Produto";
    return kind + " " + ++counts[kind];
  });
}

export function SheetEditor(props: Readonly<Props>) {
  const { sheet, all, canPublish, change, submit, cancel, onCatalog, saved, bundle } = props;
  const focusLine = useRef<number | null>(null);
  const titles = legends(sheet);
  const replace = (key: number, item: SheetItem) =>
    change({ ...sheet, lines: sheet.lines.map((line) => (line.key === key ? { key, item } : line)) });
  return (
    <SheetForm canPublish={canPublish} submit={submit} cancel={cancel} saved={saved}>
      <h3 tabIndex={-1}>{bundle ? "Composição do kit" : "Composição do produto"}</h3>
      <LinesHead kind="item" titles={["Tipo", "Item", "Quantidade por unidade"]} />
      {sheet.lines.map(({ key, item }, index) => (
        <SheetLineFields
          key={key}
          item={item}
          bundle={bundle}
          legend={itemAt(titles, index)}
          all={all}
          focus={(select) => {
            if (select && focusLine.current === key) {
              focusLine.current = null;
              select.focus();
            }
          }}
          replace={(next) => replace(key, next)}
          remove={() => change({ ...sheet, lines: sheet.lines.filter((line) => line.key !== key) })}
          onCatalog={onCatalog}
        />
      ))}
      <button
        className="add-line"
        type="button"
        onClick={() => {
          const key = (sheet.lines.at(-1)?.key ?? 0) + 1;
          focusLine.current = key;
          change({ ...sheet, lines: [...sheet.lines, { key, item: bundle ? blankBundled() : blankPiece() }] });
        }}
      >
        <span aria-hidden="true">+ </span>Adicionar item
      </button>
      <fieldset>
        <legend>{bundle ? "Roteiro do kit" : "Roteiro do produto"}</legend>
        <p>
          {bundle
            ? "Etapas do kit, como a embalagem, feitas uma vez por unidade com os produtos já prontos."
            : "Etapas do produto montado, como limpeza e embalagem, feitas depois das peças, uma vez por unidade."}
        </p>
        <RouteEditor
          title={bundle ? "Etapas do kit" : "Etapas do produto"}
          steps={sheet.productSteps}
          update={(productSteps) => change({ ...sheet, productSteps })}
          all={all}
          onCatalog={onCatalog}
        />
      </fieldset>
    </SheetForm>
  );
}
