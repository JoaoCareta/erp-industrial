import React from "react";
import { decimalFromNumber } from "@erp/shared/domain/decimal";
import { timeName } from "@erp/shared/domain/parameters";
import { displayQuantity } from "@erp/shared/format/quantity";
import { DataTable } from "@erp/shared/ui/DataTable";
import { stageName } from "@erp/shared/navigation/routes";
import { itemAt } from "@erp/shared/domain/itemAt";
import { intermediateProductReads } from "../api";
import { itemsOf, type Catalog, type FormKind, type Kind } from "../domain/catalog";
import {
  editIntermediateProduct,
  firstIntermediateProduct,
  materialStep,
  toIntermediateProductSheet,
  type EditableIntermediateProduct,
  type PublishedIntermediateProduct,
  type IntermediateProductSnapshot,
} from "../domain/intermediateProduct";
import { minutesText, timeText, unitWords, yieldText, type Words } from "../domain/cycle";
import { filledIntermediateProduct } from "../domain/filled";
import { normalizeSteps, stepMinutes, type RouteStep } from "../domain/sheet";
import { ItemSheetPage } from "./ItemSheetPage";
import { IntermediateProductEditor } from "./IntermediateProductEditor";
import { useItemSheet, type SheetModel } from "./useItemSheet";
import type { Run } from "./useRun";

type Props = {
  all: Catalog;
  /** O produto intermediário recém-cadastrado, que abre com a primeira ficha em branco. */
  initial: string;
  /** O produto intermediário pedido pelo endereço, que abre com a ficha dele. */
  requested: string;
  run: Run;
  onCatalog: (kind: Kind) => void;
  onNew: (kind: FormKind) => void;
};

const model: SheetModel<EditableIntermediateProduct, PublishedIntermediateProduct, IntermediateProductSnapshot> = {
  owner: "intermediate-products",
  edit: editIntermediateProduct,
  first: firstIntermediateProduct,
  request: toIntermediateProductSheet,
  ...intermediateProductReads,
};

/** Quanto do insumo vai numa unidade, como foi digitado: o rendimento, nas palavras da unidade dele, ou a quantidade. */
function amountText(line: PublishedIntermediateProduct["materials"][number], unit: string, words: Words): string {
  if (line.unitsYielded) return yieldText(unit, line.unitsYielded, null, words);
  return displayQuantity(decimalFromNumber(line.perUnit ?? 0), unit);
}

const text = (label: string) => ({ label, text: true }) as const;

/** O tempo da etapa por unidade e, abaixo, o parâmetro que vale para várias unidades de uma vez. */
const stepMinutesCell = (step: RouteStep) => (
  <>
    {minutesText(stepMinutes(step))}{" "}
    {step.parameters?.map(
      (p) =>
        (p.every ?? 1) > 1 && (
          <small key={p.name}>
            {timeName(p.name)} {timeText(p, "unidade")}
          </small>
        ),
    )}
  </>
);

function PublishedIntermediateProduct({ view, words }: Readonly<{ view: IntermediateProductSnapshot; words: Words }>) {
  const { sheet, materials } = view;
  const steps = normalizeSteps(sheet.steps, sheet.stageMinutes, []);
  return (
    <article className="published-sheet" aria-label={"Composição da V" + view.version}>
      <DataTable
        label="Insumos do produto intermediário"
        columns={["Insumo", "Quantidade por unidade", ...(steps.length ? [text("Consumido em")] : [])]}
        rows={sheet.materials.map((m, i) => ({
          id: m.materialId,
          cells: [
            itemAt(materials, i).material.value.name,
            amountText(m, itemAt(materials, i).unit.value.code, words),
            ...(steps.length ? [stageName(materialStep(m.step, steps))] : []),
          ],
        }))}
      />
      {steps.length > 0 && (
        <DataTable
          label="Roteiro do produto intermediário"
          columns={["Etapa", "Tempo por unidade"]}
          rows={steps.map((step) => ({ id: step.name, cells: [stageName(step.name), stepMinutesCell(step)] }))}
        />
      )}
    </article>
  );
}

/** Ficha do produto intermediário: os insumos, as etapas que a fábrica faz e o custo por unidade calculado. */
export function IntermediateProductSheetPage({ all, initial, requested, run, onCatalog, onNew }: Readonly<Props>) {
  const state = useItemSheet<EditableIntermediateProduct, PublishedIntermediateProduct, IntermediateProductSnapshot>(
    run,
    model,
    initial,
  );
  const unitId = all.material.find((m) => m.id === state.item)?.value.unitId;
  const words = unitWords(all.unit.find((u) => u.id === unitId));
  return (
    <ItemSheetPage
      label="Produto intermediário"
      create="Novo produto intermediário"
      onNew={() => onNew("intermediateProduct")}
      name={state.view?.intermediateProduct.value.name ?? ""}
      owners={itemsOf(all, "intermediateProduct")}
      requested={requested}
      per="unidade"
      state={state}
      removal={(version) =>
        "Ela sai da Engenharia, da Nova OS e de Custos, e não volta. As OS já criadas com a V" +
        version +
        " continuam abrindo normalmente."
      }
      published={state.view && <PublishedIntermediateProduct view={state.view} words={words} />}
      filled={(sheet) => filledIntermediateProduct(sheet, all)}
      fields={
        state.sheet && (
          <IntermediateProductEditor
            sheet={state.sheet}
            intermediateProduct={state.item}
            words={words}
            all={all}
            change={state.setSheet}
            onCatalog={onCatalog}
          />
        )
      }
    />
  );
}
