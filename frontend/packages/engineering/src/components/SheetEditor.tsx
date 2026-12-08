import React, { useRef } from "react";
import { outputMaterials, type Catalog, type Kind } from "../domain/catalog";
import { blankPiece, isPiece, type EditableSheet, type Piece, type MaterialLine } from "../domain/sheet";
import { RouteEditor } from "./RouteEditor";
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

/** Legendas numeradas por tipo: "Peça 1", "Material 1", na ordem da composição. */
function legends(sheet: EditableSheet): string[] {
  let pieces = 0;
  let materials = 0;
  return sheet.lines.map(({ item }) => (isPiece(item) ? "Peça " + ++pieces : "Material " + ++materials));
}

export function SheetEditor({ sheet, all, canPublish, change, submit, cancel, onCatalog }: Readonly<Props>) {
  const focusLine = useRef<number | null>(null);
  const titles = legends(sheet);
  const replace = (key: number, item: Piece | MaterialLine) =>
    change({ ...sheet, lines: sheet.lines.map((line) => (line.key === key ? { key, item } : line)) });
  return (
    <form
      className="sheet-editor"
      onSubmit={(e) => {
        e.preventDefault();
        submit((e.nativeEvent as SubmitEvent).submitter?.getAttribute("value") === "publish");
      }}
    >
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
      <fieldset>
        <legend>Roteiro do produto</legend>
        <p>Etapas do produto montado, como limpeza e embalagem, feitas depois das peças, uma vez por kit.</p>
        <RouteEditor
          title="Etapas do produto"
          steps={sheet.productSteps}
          update={(productSteps) => change({ ...sheet, productSteps })}
          all={all}
          onCatalog={onCatalog}
        />
      </fieldset>
      <div className="row">
        <button type="submit" value="save">
          Salvar rascunho
        </button>
        {canPublish && (
          <button type="submit" value="publish">
            Publicar ficha
          </button>
        )}
        <button type="button" onClick={cancel}>
          Cancelar edição
        </button>
      </div>
    </form>
  );
}
