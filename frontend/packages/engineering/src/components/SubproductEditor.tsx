import React from "react";
import { ItemSearch } from "@erp/shared/ui/ItemSearch";
import { itemsOf, type Catalog, type Kind } from "../domain/catalog";
import {
  blankSubproductLine,
  withSubproductSteps,
  type EditableSubproduct,
  type SubproductLine,
} from "../domain/subproduct";
import "../engineering.css";
import { RouteEditor } from "./RouteEditor";

type Props = {
  sheet: EditableSubproduct;
  all: Catalog;
  canPublish: boolean;
  change: (sheet: EditableSubproduct) => void;
  submit: (publish: boolean) => void;
  cancel: () => void;
  onCatalog: (kind: Kind) => void;
};
type LineProps = Pick<Props, "all" | "onCatalog"> & {
  line: SubproductLine;
  legend: string;
  replace: (line: SubproductLine) => void;
  remove: () => void;
};

/** Uma matéria-prima do subproduto: só matéria-prima entra, nunca outro subproduto. */
function MaterialFields({ line, legend, all, replace, remove, onCatalog }: Readonly<LineProps>) {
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
      <label>
        Quantidade por unidade{" "}
        <input
          type="number"
          min={0.000001}
          step={0.000001}
          required
          value={line.perUnit}
          onChange={(e) => replace({ ...line, perUnit: e.target.value })}
        />
      </label>
      <span className="sheet-line-unit">{all.unit.find((u) => u.id === line.unitId)?.value.code}</span>
      <button type="button" className="sheet-line-remove" onClick={remove}>
        Remover matéria-prima
      </button>
    </fieldset>
  );
}

/** Editor da ficha do subproduto: matérias-primas e minutos de cada etapa, tudo por unidade do subproduto. */
export function SubproductEditor({ sheet, all, canPublish, change, submit, cancel, onCatalog }: Readonly<Props>) {
  const replace = (next: SubproductLine) =>
    change({ ...sheet, lines: sheet.lines.map((line) => (line.key === next.key ? next : line)) });
  return (
    <form
      className="sheet-editor"
      onSubmit={(e) => {
        e.preventDefault();
        submit((e.nativeEvent as SubmitEvent).submitter?.getAttribute("value") === "publish");
      }}
    >
      <h3>Composição do subproduto</h3>
      <p>Quantidades e minutos por unidade do subproduto.</p>
      {sheet.lines.map((line, index) => (
        <MaterialFields
          key={line.key}
          line={line}
          legend={"Matéria-prima " + (index + 1)}
          all={all}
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
        update={(steps) => change(withSubproductSteps(sheet, steps))}
      />
      {sheet.steps.map((step) => (
        <label key={step}>
          Minutos por unidade em {step}
          <input
            type="number"
            min="0"
            step="any"
            placeholder="0"
            value={sheet.minutes[step] ?? ""}
            onChange={(e) => change({ ...sheet, minutes: { ...sheet.minutes, [step]: e.target.value } })}
          />
        </label>
      ))}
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
