import React from "react";
import { decimalFromNumber } from "@erp/shared/domain/decimal";
import { timeName } from "@erp/shared/domain/parameters";
import { displayQuantity } from "@erp/shared/format/quantity";
import { itemsOf, type Catalog, type Kind } from "../domain/catalog";
import {
  editSubproduct,
  firstSubproduct,
  materialStep,
  toSubproductSheet,
  type EditableSubproduct,
  type PublishedSubproduct,
  type SubproductSnapshot,
} from "../domain/subproduct";
import { minutesText, timeText, unitWords, yieldText, type Words } from "../domain/cycle";
import { filledSubproduct } from "../domain/filled";
import { normalizeSteps, stepMinutes } from "../domain/sheet";
import { ItemSheetPage } from "./ItemSheetPage";
import { SubproductEditor } from "./SubproductEditor";
import { useItemSheet, type SheetModel } from "./useItemSheet";
import type { Run } from "./useRun";

type Props = { all: Catalog; catalog: React.ReactNode; run: Run; onCatalog: (kind: Kind) => void };

const model: SheetModel<EditableSubproduct, PublishedSubproduct> = {
  owner: "subproducts",
  edit: editSubproduct,
  first: firstSubproduct,
  request: toSubproductSheet,
};

/** Quanto do insumo vai numa unidade, como foi digitado: o rendimento, nas palavras da unidade dele, ou a quantidade. */
function amountText(line: PublishedSubproduct["materials"][number], unit: string, words: Words): string {
  if (line.unitsYielded) return yieldText(unit, line.unitsYielded, null, words);
  return displayQuantity(decimalFromNumber(line.perUnit ?? 0), unit);
}

function PublishedSubproduct({ view, words }: Readonly<{ view: SubproductSnapshot; words: Words }>) {
  const { sheet, materials } = view;
  const steps = normalizeSteps(sheet.steps, sheet.stageMinutes, []);
  return (
    <article className="published-sheet">
      <h3>
        {view.subproduct.value.name} · V{view.version}
      </h3>
      <ul>
        {sheet.materials.map((m, i) => (
          <li key={m.materialId}>
            {materials[i].material.value.name} · {amountText(m, materials[i].unit.value.code, words)} · Consumido em{" "}
            {materialStep(m.step, steps)}
          </li>
        ))}
        {steps.map((step) => (
          <li key={step.name}>
            {step.name} · {minutesText(stepMinutes(step))}
            {step.parameters?.map(
              (p) =>
                (p.every ?? 1) > 1 && (
                  <small key={p.name}>
                    {" "}
                    · {timeName(p.name)} {timeText(p, "unidade")}
                  </small>
                ),
            )}
          </li>
        ))}
      </ul>
    </article>
  );
}

/** Ficha do subproduto: os insumos, as etapas que a fábrica faz e o custo por unidade calculado. */
export function SubproductSheetPage({ all, catalog, run, onCatalog }: Readonly<Props>) {
  const state = useItemSheet<EditableSubproduct, PublishedSubproduct, SubproductSnapshot>(run, model);
  const unitId = all.material.find((m) => m.id === state.item)?.value.unitId;
  const words = unitWords(all.unit.find((u) => u.id === unitId));
  return (
    <ItemSheetPage
      title="Ficha do subproduto e roteiro"
      intro="Selecione um subproduto para consultar os insumos e as etapas de cada unidade."
      label="Subproduto"
      owners={itemsOf(all, "subproduct")}
      per="unidade"
      state={state}
      catalog={catalog}
      removal={(version) =>
        "Ela sai da Engenharia, da Nova OS e de Custos, e não volta. As OS já criadas com a V" +
        version +
        " continuam abrindo normalmente."
      }
      published={state.view && <PublishedSubproduct view={state.view} words={words} />}
      filled={(sheet) => filledSubproduct(sheet, all)}
      fields={
        state.sheet && (
          <SubproductEditor
            sheet={state.sheet}
            subproduct={state.item}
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
