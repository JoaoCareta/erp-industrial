import React, { useRef } from "react";
import type { Catalog, Kind } from "../domain/catalog";
import { blankPiece, isPiece, type EditableSheet, type Piece, type MaterialLine } from "../domain/sheet";
import { RouteEditor } from "./RouteEditor";
import { SheetForm } from "./SheetForm";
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
};

/** Legendas numeradas por tipo: "Peça 1", "Item direto 1", na ordem da composição. */
function legends(sheet: EditableSheet): string[] {
  let pieces = 0;
  let materials = 0;
  return sheet.lines.map(({ item }) => (isPiece(item) ? "Peça " + ++pieces : "Item direto " + ++materials));
}

export function SheetEditor(props: Readonly<Props>) {
  const { sheet, all, canPublish, change, submit, cancel, onCatalog, saved } = props;
  const focusLine = useRef<number | null>(null);
  const titles = legends(sheet);
  const replace = (key: number, item: Piece | MaterialLine) =>
    change({ ...sheet, lines: sheet.lines.map((line) => (line.key === key ? { key, item } : line)) });
  return (
    <SheetForm canPublish={canPublish} submit={submit} cancel={cancel} saved={saved}>
      <h3>Composição do produto</h3>
      {sheet.lines.map(({ key, item }, index) => (
        <SheetLineFields
          key={key}
          item={item}
          legend={titles[index]}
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
          change({ ...sheet, lines: [...sheet.lines, { key, item: blankPiece() }] });
        }}
      >
        <span aria-hidden="true">+ </span>Adicionar item
      </button>
      <fieldset>
        <legend>Roteiro do produto</legend>
        <p>Etapas do produto montado, como limpeza e embalagem, feitas depois das peças, uma vez por unidade.</p>
        <RouteEditor
          title="Etapas do produto"
          steps={sheet.productSteps}
          update={(productSteps) => change({ ...sheet, productSteps })}
          all={all}
          onCatalog={onCatalog}
        />
      </fieldset>
    </SheetForm>
  );
}
