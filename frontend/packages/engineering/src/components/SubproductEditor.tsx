import React from "react";
import { ItemSearch } from "@erp/shared/ui/ItemSearch";
import { itemsOf, type Catalog, type Kind } from "../domain/catalog";
import type { Words } from "../domain/cycle";
import { blankSubproductLine, materialStep, type EditableSubproduct, type SubproductLine } from "../domain/subproduct";
import "../engineering.css";
import { MaterialAmount } from "./MaterialAmount";
import { RouteEditor } from "./RouteEditor";

type Props = {
  sheet: EditableSubproduct;
  /** A unidade do subproduto em palavras, para o rendimento: `placa`, `placas`. */
  words: Words;
  all: Catalog;
  change: (sheet: EditableSubproduct) => void;
  onCatalog: (kind: Kind) => void;
};
type LineProps = Pick<Props, "all" | "words" | "onCatalog"> & {
  line: SubproductLine;
  steps: EditableSubproduct["steps"];
  legend: string;
  replace: (line: SubproductLine) => void;
  remove: () => void;
};

/**
 * Uma matéria-prima do subproduto: só matéria-prima entra, nunca outro subproduto. Com o roteiro, ela diz a etapa que a
 * consome (dia na fábrica, A2-25).
 */
function MaterialFields({ line, steps, legend, all, words, replace, remove, onCatalog }: Readonly<LineProps>) {
  return (
    <fieldset>
      <legend>{legend}</legend>
      <ItemSearch
        label="Matéria-prima do subproduto"
        items={itemsOf(all, "material")}
        id={line.materialId}
        choose={(id) =>
          replace({ ...line, materialId: id, unitId: all.material.find((m) => m.id === id)?.value.unitId ?? "" })
        }
        create={{ label: "Cadastrar matéria-prima", open: () => onCatalog("material") }}
      />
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
                {name}
              </option>
            ))}
          </select>
        </label>
      )}
      <button type="button" className="sheet-line-remove" onClick={remove}>
        Remover matéria-prima
      </button>
    </fieldset>
  );
}

/** Campos da ficha do subproduto: matérias-primas e etapas com setor e tempo, tudo por unidade do subproduto. */
export function SubproductEditor({ sheet, words, all, change, onCatalog }: Readonly<Props>) {
  const replace = (next: SubproductLine) =>
    change({ ...sheet, lines: sheet.lines.map((line) => (line.key === next.key ? next : line)) });
  return (
    <>
      <h3>Composição do subproduto</h3>
      <p>Quantidades e minutos por unidade do subproduto.</p>
      {sheet.lines.map((line, index) => (
        <MaterialFields
          key={line.key}
          line={line}
          steps={sheet.steps}
          legend={"Matéria-prima " + (index + 1)}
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
        <span aria-hidden="true">+ </span>Adicionar matéria-prima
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
