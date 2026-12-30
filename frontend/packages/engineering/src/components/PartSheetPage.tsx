import React from "react";
import { decimalFromNumber } from "@erp/shared/domain/decimal";
import { timeName } from "@erp/shared/domain/parameters";
import { displayQuantity } from "@erp/shared/format/quantity";
import { DataTable } from "@erp/shared/ui/DataTable";
import { keyed } from "@erp/shared/ui/keyed";
import { stageName } from "@erp/shared/navigation/routes";
import { itemAt } from "@erp/shared/domain/itemAt";
import { partReads } from "../api";
import type { Catalog, FormKind, Kind } from "../domain/catalog";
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
import { normalizeSteps, type RouteStep } from "../domain/sheet";
import { ItemSheetPage } from "./ItemSheetPage";
import { OutdatedProducts } from "./OutdatedProducts";
import { PartEditor } from "./PartEditor";
import { useItemSheet, type SheetModel } from "./useItemSheet";
import type { Run } from "./useRun";

type Props = {
  all: Catalog;
  /** A peça recém-cadastrada, que abre com a primeira ficha em branco. */
  initial: string;
  /** A peça pedida pelo endereço, que abre com a ficha dela. */
  requested: string;
  run: Run;
  onCatalog: (kind: Kind) => void;
  onNew: (kind: FormKind) => void;
};

const model: SheetModel<EditablePart, PublishedPart, PartSnapshot> = {
  owner: "parts",
  edit: (sheet, sectors) => editPart(currentPart(sheet), sectors),
  first: firstPart,
  request: toPartSheet,
  ...partReads,
};

/** Quanto do insumo vai na peça: o rendimento conta as peças que 1 unidade rende. */
function amountText(input: PublishedPart["inputs"][number], unit: string): string {
  if (input.piecesPerUnit) return yieldText(unit, input.piecesPerUnit, input.unitsPerCycle);
  return displayQuantity(decimalFromNumber(input.perPiece ?? 0), unit);
}

const text = (label: string) => ({ label, text: true }) as const;

function PublishedPartSheet({ view }: Readonly<{ view: PartSnapshot }>) {
  const { materials } = view;
  const sheet = currentPart(view.sheet);
  const steps = normalizeSteps(sheet.steps, sheet.stageMinutes, []);
  return (
    <article className="published-sheet" aria-label={"Composição da V" + view.version}>
      <DataTable
        label="Insumos da peça"
        columns={["Insumo", "Quantidade por peça", text("Consumido em")]}
        rows={sheet.inputs.map((input, i) => ({
          id: input.materialId,
          cells: [
            itemAt(materials, i).material.value.name,
            amountText(input, itemAt(materials, i).unit.value.code),
            stageName(consumedAt(input, steps)),
          ],
        }))}
      />
      <DataTable
        label="Roteiro da peça"
        columns={["Etapa", text("Tempo")]}
        rows={steps.map((step) => ({
          id: step.name,
          cells: [stageName(step.name), <StepTimes key="times" step={step} />],
        }))}
      />
    </article>
  );
}

/** Os tempos da etapa, um por linha: "Tempo de corte · 2 min por peça". */
function StepTimes({ step }: Readonly<{ step: RouteStep }>) {
  const times = (step.parameters ?? []).filter((p) => p.kind === "time");
  if (!times.length) return "—";
  return (
    <div>
      {keyed(times, (time) => time.name).map(({ key, item }) => (
        <div key={key}>
          {timeName(item.name)} · {timeText(item, "peça")}
        </div>
      ))}
    </div>
  );
}

/** Ficha da peça: matérias-primas e produtos intermediários por peça, onde cada um é consumido, o roteiro e o custo por peça. */
export function PartSheetPage({ all, initial, requested, run, onCatalog, onNew }: Readonly<Props>) {
  const state = useItemSheet<EditablePart, PublishedPart, PartSnapshot>(run, model, initial);
  return (
    <ItemSheetPage
      label="Peça"
      create="Nova peça"
      onNew={() => onNew("part")}
      name={state.view?.part.value.name ?? ""}
      owners={all.part}
      requested={requested}
      per="peça"
      state={state}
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
