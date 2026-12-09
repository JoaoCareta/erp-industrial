import React from "react";
import { TYPED_STEP } from "@erp/shared/domain/decimal";
import { ItemSearch } from "@erp/shared/ui/ItemSearch";
import type { Catalog, Kind } from "../domain/catalog";
import { blankPartLine, consumedAt, withPartRoute, type EditablePart, type PartLine } from "../domain/part";
import "../engineering.css";
import { PieceRouteFields } from "./PieceRouteFields";

type Props = {
  sheet: EditablePart;
  all: Catalog;
  change: (sheet: EditablePart) => void;
  onCatalog: (kind: Kind) => void;
};
type LineProps = Pick<Props, "all" | "onCatalog"> & {
  line: PartLine;
  legend: string;
  steps: string[];
  replace: (line: PartLine) => void;
  remove: () => void;
};

/** Um insumo da peça: matéria-prima ou subproduto, a quantidade por peça ou a placa do corte, e a etapa que o consome. */
function InputFields({ line, legend, steps, all, replace, remove, onCatalog }: Readonly<LineProps>) {
  return (
    <fieldset>
      <legend>{legend}</legend>
      <ItemSearch
        label="Insumo da peça"
        items={all.material}
        id={line.materialId}
        choose={(id) =>
          replace({ ...line, materialId: id, unitId: all.material.find((m) => m.id === id)?.value.unitId ?? "" })
        }
        create={{ label: "Cadastrar material", open: () => onCatalog("material") }}
      />
      <label>
        <input type="checkbox" checked={line.plate} onChange={(e) => replace({ ...line, plate: e.target.checked })} />
        <span>Placa do corte</span>
      </label>
      {line.plate ? (
        <span>Contada pelas peças por placa</span>
      ) : (
        <label>
          Quantidade por peça{" "}
          <input
            type="number"
            min={TYPED_STEP}
            step={TYPED_STEP}
            required
            value={line.perPiece}
            onChange={(e) => replace({ ...line, perPiece: e.target.value })}
          />
        </label>
      )}
      <span className="sheet-line-unit">{all.unit.find((u) => u.id === line.unitId)?.value.code}</span>
      <label>
        Consumido em{" "}
        <select
          value={consumedAt(
            line,
            steps.map((name) => ({ name })),
          )}
          onChange={(e) => replace({ ...line, step: e.target.value })}
        >
          {steps.map((step) => (
            <option key={step} value={step}>
              {step}
            </option>
          ))}
        </select>
      </label>
      <button type="button" className="sheet-line-remove" onClick={remove}>
        Remover insumo
      </button>
    </fieldset>
  );
}

/** Campos da ficha da peça: os insumos, cada um com a etapa que o consome, e o roteiro com o tempo por peça. */
export function PartEditor({ sheet, all, change, onCatalog }: Readonly<Props>) {
  const replace = (next: PartLine) =>
    change({ ...sheet, lines: sheet.lines.map((line) => (line.key === next.key ? next : line)) });
  return (
    <>
      <h3>Composição da peça</h3>
      <p>Quantidades e minutos por peça.</p>
      {sheet.lines.map((line, index) => (
        <InputFields
          key={line.key}
          line={line}
          legend={"Insumo " + (index + 1)}
          steps={sheet.route.steps.map((step) => step.name)}
          all={all}
          replace={replace}
          remove={() => change({ ...sheet, lines: sheet.lines.filter((other) => other.key !== line.key) })}
          onCatalog={onCatalog}
        />
      ))}
      <button
        className="add-line"
        type="button"
        onClick={() => change({ ...sheet, lines: [...sheet.lines, blankPartLine((sheet.lines.at(-1)?.key ?? 0) + 1)] })}
      >
        <span aria-hidden="true">+ </span>Adicionar insumo
      </button>
      <PieceRouteFields
        piece={sheet.route}
        per="peça"
        update={(route) => change(withPartRoute(sheet, route))}
        all={all}
        onCatalog={onCatalog}
      />
    </>
  );
}
