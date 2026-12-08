import React, { useRef } from "react";
import { outputMaterials, type Catalog, type Kind } from "../domain/catalog";
import { blankPiece, isPiece, type EditableSheet, type Piece, type MaterialLine } from "../domain/sheet";
import { SheetForm } from "./SheetForm";
import { SheetLineFields } from "./SheetLineFields";

type Props = {
  sheet: EditableSheet;
  all: Catalog;
  canPublish: boolean;
  change: (sheet: EditableSheet) => void;
  submit: (publish: boolean) => void;
  cancel: () => void;
  onCatalog: (kind: Kind) => void;
};

function OutputSelect({ sheet, all, change }: Readonly<Pick<Props, "sheet" | "all" | "change">>) {
  return (
    <label>
      Destino da produção{" "}
      <select
        value={sheet.output?.materialId ?? ""}
        onChange={(e) => {
          const item = all.material.find((m) => m.id === e.target.value);
          change({
            ...sheet,
            output: item?.value.unitId ? { materialId: item.id, unitId: item.value.unitId } : null,
          });
        }}
      >
        <option value="">Estoque de kits acabados</option>
        {outputMaterials(all).map(({ item, unitCode }) => (
          <option key={item.id} value={item.id}>
            {item.value.code} · {item.value.name} ({unitCode})
          </option>
        ))}
      </select>
    </label>
  );
}

/** Legendas numeradas por tipo: "Peça 1", "Item direto 1", na ordem da composição. */
function legends(sheet: EditableSheet): string[] {
  let pieces = 0;
  let materials = 0;
  return sheet.lines.map(({ item }) => (isPiece(item) ? "Peça " + ++pieces : "Item direto " + ++materials));
}

export function SheetEditor({ sheet, all, canPublish, change, submit, cancel, onCatalog }: Readonly<Props>) {
  const focusLine = useRef<number | null>(null);
  const titles = legends(sheet);
  const replace = (key: number, item: Piece | MaterialLine) =>
    change({ ...sheet, lines: sheet.lines.map((line) => (line.key === key ? { key, item } : line)) });
  return (
    <SheetForm canPublish={canPublish} submit={submit} cancel={cancel}>
      <h3>Composição do produto</h3>
      <OutputSelect sheet={sheet} all={all} change={change} />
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
    </SheetForm>
  );
}
