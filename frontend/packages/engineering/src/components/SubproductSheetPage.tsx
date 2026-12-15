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
import { minutesText, timeText } from "../domain/cycle";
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

function PublishedSubproduct({ view }: Readonly<{ view: SubproductSnapshot }>) {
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
            {materials[i].material.value.name} ·{" "}
            {displayQuantity(decimalFromNumber(m.perUnit), materials[i].unit.value.code)} · Consumido em{" "}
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

/** Ficha do subproduto: só matérias-primas, as etapas que a fábrica faz e o custo por unidade calculado. */
export function SubproductSheetPage({ all, catalog, run, onCatalog }: Readonly<Props>) {
  const state = useItemSheet<EditableSubproduct, PublishedSubproduct, SubproductSnapshot>(run, model);
  return (
    <ItemSheetPage
      title="Ficha do subproduto e roteiro"
      intro="Selecione um subproduto para consultar as matérias-primas e as etapas de cada unidade."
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
      published={state.view && <PublishedSubproduct view={state.view} />}
      fields={
        state.sheet && <SubproductEditor sheet={state.sheet} all={all} change={state.setSheet} onCatalog={onCatalog} />
      }
    />
  );
}
