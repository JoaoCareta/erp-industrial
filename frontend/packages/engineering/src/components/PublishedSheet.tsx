import React from "react";
import { DataTable, type TableColumn } from "@erp/shared/ui/DataTable";
import { stageName } from "@erp/shared/navigation/routes";
import { itemAt } from "@erp/shared/domain/itemAt";
import {
  frozenPart,
  materialTotals,
  normalizeSteps,
  pieceSteps,
  stepName,
  type Snapshot,
  type StoredStep,
} from "../domain/sheet";
import { CyclePlanner } from "./CyclePlanner";

const route = (steps: StoredStep[]) => steps.map((step) => stageName(stepName(step))).join(" → ");
/** As peças trazem as etapas e a versão da ficha delas; o kit de produtos não tem peças, e as colunas saem. */
const pieceColumns: TableColumn[] = [
  { label: "Etapas", text: true },
  { label: "Ficha da peça", text: true },
];
const quantity = new Intl.NumberFormat("pt-BR", { maximumFractionDigits: 6 });

/**
 * A versão publicada: cada peça pelo roteiro da ficha dela congelada na versão ou, no formato antigo, pelo da linha; o
 * consumo previsto por kit (produto e etapas somados) e o roteiro do produto. Na ficha do kit de produtos (ADR 0028), os
 * produtos por unidade no lugar das peças e o roteiro do kit.
 */
export function PublishedSheet({ view }: Readonly<{ view: Snapshot }>) {
  const productSteps = view.sheet.productSteps ?? [];
  const pieces = view.sheet.pieces.map((p, i) => ({
    name: itemAt(view.parts, i).value.name,
    quantity: p.quantity,
    steps: pieceSteps(view, p),
  }));
  // O roteiro do produto conta kits.
  const kit = { name: view.product.value.name, quantity: 1, steps: normalizeSteps(productSteps, undefined, []) };
  const bundled = view.sheet.bundleLines ?? [];
  const blank = pieces.length ? ["—", "—"] : [];
  const rows = [
    ...bundled.map((line, i) => ({
      id: line.productId,
      cells: [view.bundled?.[i]?.value.name, line.quantity, ...blank],
    })),
    ...view.sheet.pieces.map((p, i) => {
      const frozen = frozenPart(view, p);
      return {
        id: p.partId,
        cells: [
          itemAt(pieces, i).name,
          p.quantity,
          route(itemAt(pieces, i).steps),
          frozen ? "V" + frozen.version : "—",
        ],
      };
    }),
    ...materialTotals(view.sheet).map((m, i) => ({
      id: m.materialId,
      cells: [
        itemAt(view.materials, i).material.value.name,
        quantity.format(m.quantity) + " " + itemAt(view.materials, i).unit.value.code,
        ...blank,
      ],
    })),
  ];
  return (
    <article className="published-sheet" aria-label={"Composição da V" + view.version}>
      {view.output && (
        <p>
          Intermediário produzido · {view.output.materialCode} · {view.output.materialName} ({view.output.unitCode})
        </p>
      )}
      <DataTable
        label="Composição"
        columns={["Item", "Quantidade por unidade", ...(pieces.length ? pieceColumns : [])]}
        rows={rows}
      />
      {productSteps.length > 0 && (
        <p>
          {bundled.length ? "Roteiro do kit" : "Roteiro do produto"} · {route(productSteps)}
        </p>
      )}
      <CyclePlanner pieces={[...pieces, kit]} />
    </article>
  );
}
