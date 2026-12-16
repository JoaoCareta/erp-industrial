import React from "react";
import { decimalFromNumber } from "@erp/shared/domain/decimal";
import { timeName } from "@erp/shared/domain/parameters";
import { displayQuantity } from "@erp/shared/format/quantity";
import { keyed } from "@erp/shared/ui/keyed";
import type { Catalog, Kind } from "../domain/catalog";
import { timeText, yieldText } from "../domain/cycle";
import { filledPart } from "../domain/filled";
import { currentPart } from "../domain/legacyCut";
import {
  consumedAt,
  editPart,
  firstPart,
  toPartSheet,
  type EditablePart,
  type PartSnapshot,
  type PublishedPart,
} from "../domain/part";
import { ItemSheetPage } from "./ItemSheetPage";
import { OutdatedProducts } from "./OutdatedProducts";
import { PartEditor } from "./PartEditor";
import { useItemSheet, type SheetModel } from "./useItemSheet";
import type { Run } from "./useRun";

type Props = { all: Catalog; catalog: React.ReactNode; run: Run; onCatalog: (kind: Kind) => void };

const model: SheetModel<EditablePart, PublishedPart> = {
  owner: "parts",
  edit: (sheet, sectors) => editPart(currentPart(sheet), sectors),
  first: firstPart,
  request: toPartSheet,
};

/** Quanto do insumo vai na peça: o rendimento conta as peças que 1 unidade rende. */
function amountText(input: PublishedPart["inputs"][number], unit: string): string {
  if (input.piecesPerUnit) return yieldText(unit, input.piecesPerUnit, input.unitsPerCycle);
  return displayQuantity(decimalFromNumber(input.perPiece ?? 0), unit);
}

function PublishedPartSheet({ view }: Readonly<{ view: PartSnapshot }>) {
  const { materials } = view;
  const sheet = currentPart(view.sheet);
  const times = sheet.steps.flatMap((step) =>
    (step.parameters ?? []).filter((p) => p.kind === "time").map((time) => ({ step: step.name, time })),
  );
  return (
    <article className="published-sheet">
      <h3>
        {view.part.value.name} · V{view.version}
      </h3>
      <ul>
        {sheet.inputs.map((input, i) => (
          <li key={input.materialId}>
            {materials[i].material.value.name} · {amountText(input, materials[i].unit.value.code)} · Consumido em{" "}
            {consumedAt(input, sheet.steps)}
          </li>
        ))}
        <li>Roteiro: {sheet.steps.map((step) => step.name).join(" → ")}</li>
        {keyed(times, ({ step, time }) => step + time.name).map(({ key, item: { step, time } }) => (
          <li key={key}>
            {timeName(time.name)} · {timeText(time, "peça")} <small>· {step}</small>
          </li>
        ))}
      </ul>
    </article>
  );
}

/** Ficha da peça: matérias-primas e subprodutos por peça, onde cada um é consumido, o roteiro e o custo por peça. */
export function PartSheetPage({ all, catalog, run, onCatalog }: Readonly<Props>) {
  const state = useItemSheet<EditablePart, PublishedPart, PartSnapshot>(run, model);
  return (
    <ItemSheetPage
      title="Ficha da peça e roteiro"
      intro="Selecione uma peça para consultar os insumos, as etapas e o custo de cada peça."
      label="Peça"
      owners={all.part}
      per="peça"
      state={state}
      catalog={catalog}
      removal={(version) =>
        "Ela sai da Engenharia e não volta. Os produtos já publicados e as OS já criadas com a V" +
        version +
        " desta peça não mudam."
      }
      published={
        state.view && (
          <>
            <PublishedPartSheet view={state.view} />
            {state.view.version === state.latest && <OutdatedProducts part={state.item} run={run} />}
          </>
        )
      }
      filled={(sheet) => filledPart(sheet, all)}
      fields={state.sheet && <PartEditor sheet={state.sheet} all={all} change={state.setSheet} onCatalog={onCatalog} />}
    />
  );
}
