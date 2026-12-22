import React from "react";
import { ItemSearch } from "@erp/shared/ui/ItemSearch";
import { stageName } from "@erp/shared/navigation/routes";
import type { Catalog, Item, Kind } from "../domain/catalog";
import type { Words } from "../domain/cycle";
import { blankSubproductLine, materialStep, type EditableSubproduct, type SubproductLine } from "../domain/subproduct";
import "../engineering.css";
import { MaterialAmount } from "./MaterialAmount";
import { Refusable } from "./Refusable";
import { RouteEditor } from "./RouteEditor";
import { LinesHead, RemoveLine } from "./SheetLine";

type Props = {
  sheet: EditableSubproduct;
  /** O subproduto da ficha, que não entra nela mesma. */
  subproduct: string;
  /** A unidade do subproduto em palavras, para o rendimento: `placa`, `placas`. */
  words: Words;
  all: Catalog;
  change: (sheet: EditableSubproduct) => void;
  onCatalog: (kind: Kind) => void;
};
type LineProps = Pick<Props, "all" | "words" | "onCatalog"> & {
  line: SubproductLine;
  items: Item[];
  steps: EditableSubproduct["steps"];
  legend: string;
  replace: (line: SubproductLine) => void;
  remove: () => void;
};

/**
 * Um insumo do subproduto: matéria-prima ou outro subproduto (ADR 0027). Com o roteiro, ele diz a etapa que o consome (dia na
 * fábrica, A2-25).
 */
function MaterialFields({ line, items, steps, legend, all, words, replace, remove, onCatalog }: Readonly<LineProps>) {
  return (
    <fieldset className="sheet-line input-line">
      <legend>{legend}</legend>
      <Refusable missing="Escolha o insumo na lista.">
        <ItemSearch
          label="Insumo do subproduto"
          items={items}
          id={line.materialId}
          choose={(id) =>
            replace({ ...line, materialId: id, unitId: all.material.find((m) => m.id === id)?.value.unitId ?? "" })
          }
          create={{ label: "Cadastrar material", open: () => onCatalog("material") }}
        />
      </Refusable>
      <MaterialAmount
        line={line}
        unit={all.unit.find((u) => u.id === line.unitId)?.value.code}
        words={words}
        replace={replace}
      />
      {steps.length > 0 && (
        <label>
          Consumido em{" "}
          <select value={materialStep(line.step, steps)} onChange={(e) => replace({ ...line, step: e.target.value })}>
            {steps.map(({ name }) => (
              <option key={name} value={name}>
                {stageName(name)}
              </option>
            ))}
          </select>
        </label>
      )}
      <RemoveLine what="insumo" legend={legend} blank={!line.materialId} remove={remove} />
    </fieldset>
  );
}

/** Campos da ficha do subproduto: insumos e etapas com setor e tempo, tudo por unidade do subproduto. */
export function SubproductEditor({ sheet, subproduct, words, all, change, onCatalog }: Readonly<Props>) {
  const replace = (next: SubproductLine) =>
    change({ ...sheet, lines: sheet.lines.map((line) => (line.key === next.key ? next : line)) });
  const items = all.material.filter((m) => m.id !== subproduct);
  return (
    <>
      <h3 tabIndex={-1}>Composição do subproduto</h3>
      <p>Quantidades e minutos por unidade do subproduto.</p>
      <LinesHead
        kind="input"
        titles={["Insumo", "Informar por", "Quantidade", ...(sheet.steps.length ? ["Consumido em"] : [])]}
      />
      {sheet.lines.map((line, index) => (
        <MaterialFields
          key={line.key}
          line={line}
          items={items}
          steps={sheet.steps}
          legend={"Insumo " + (index + 1)}
          all={all}
          words={words}
          replace={replace}
          remove={() => change({ ...sheet, lines: sheet.lines.filter((other) => other.key !== line.key) })}
          onCatalog={onCatalog}
        />
      ))}
      <button
        className="add-line"
        type="button"
        onClick={() =>
          change({ ...sheet, lines: [...sheet.lines, blankSubproductLine((sheet.lines.at(-1)?.key ?? 0) + 1)] })
        }
      >
        <span aria-hidden="true">+ </span>Adicionar insumo
      </button>
      <RouteEditor
        title="Etapas do subproduto"
        steps={sheet.steps}
        update={(steps) => change({ ...sheet, steps })}
        all={all}
        onCatalog={onCatalog}
        per="unidade"
        materials={false}
      />
    </>
  );
}
