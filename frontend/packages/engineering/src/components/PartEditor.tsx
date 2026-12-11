import React, { useMemo } from "react";
import { SHEET_QUANTITY_DIGITS } from "@erp/shared/domain/decimal";
import { moneyText } from "@erp/shared/format/money";
import { AmountInput } from "@erp/shared/ui/AmountInput";
import { ItemSearch } from "@erp/shared/ui/ItemSearch";
import type { Catalog, Kind } from "../domain/catalog";
import { consumedAt, inputsAt, withInput, withPartRoute, type EditablePart, type PartLine } from "../domain/part";
import type { RouteStep } from "../domain/sheet";
import "../engineering.css";
import { PieceRouteFields } from "./PieceRouteFields";
import { PartInputs } from "./StepUnit";

type Props = {
  sheet: EditablePart;
  all: Catalog;
  change: (sheet: EditablePart) => void;
  onCatalog: (kind: Kind) => void;
};
type LineProps = Pick<Props, "all" | "onCatalog"> & {
  line: PartLine;
  legend: string;
  steps: RouteStep[];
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
          <AmountInput
            required
            places={SHEET_QUANTITY_DIGITS}
            value={moneyText(line.perPiece, SHEET_QUANTITY_DIGITS)}
            onValue={(perPiece) => replace({ ...line, perPiece })}
          />
        </label>
      )}
      <span className="sheet-line-unit">{all.unit.find((u) => u.id === line.unitId)?.value.code}</span>
      <label>
        Consumido em{" "}
        <select value={consumedAt(line, steps)} onChange={(e) => replace({ ...line, step: e.target.value })}>
          {steps.map(({ name }) => (
            <option key={name} value={name}>
              {name}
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
  // O cartão da etapa lista os insumos consumidos nela e cria o insumo já consumido nela (decisão D1).
  const inputs = useMemo(
    () => ({ at: (step: string) => inputsAt(sheet, all, step), add: (step: string) => change(withInput(sheet, step)) }),
    [sheet, all, change],
  );
  return (
    <>
      <h3>Composição da peça</h3>
      <p>Quantidades e minutos por peça.</p>
      {sheet.lines.map((line, index) => (
        <InputFields
          key={line.key}
          line={line}
          legend={"Insumo " + (index + 1)}
          steps={sheet.route.steps}
          all={all}
          replace={replace}
          remove={() => change({ ...sheet, lines: sheet.lines.filter((other) => other.key !== line.key) })}
          onCatalog={onCatalog}
        />
      ))}
      <button className="add-line" type="button" onClick={() => change(withInput(sheet))}>
        <span aria-hidden="true">+ </span>Adicionar insumo
      </button>
      <PartInputs.Provider value={inputs}>
        <PieceRouteFields
          piece={sheet.route}
          per="peça"
          update={(route) => change(withPartRoute(sheet, route))}
          all={all}
          onCatalog={onCatalog}
        />
      </PartInputs.Provider>
    </>
  );
}
