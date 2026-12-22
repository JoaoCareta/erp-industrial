import React from "react";
import { displayQuantity } from "@erp/shared/format/quantity";
import { StatusLine } from "@erp/shared/ui/StatusLine";
import { aligned, some } from "../domain/aligned";
import type { Execution } from "../domain/execution";
import {
  closedMaterial,
  cutRounding,
  perUnit,
  type ConsumptionSummary,
  type MaterialAvailability,
  type Order,
  type OrderMaterial,
} from "../domain/order";
import { ProductionError } from "./common";
import { MaterialTable, Short, UsedMaterials, type MaterialLine } from "./MaterialTable";

type Progress = { value: Execution | "error" | null; reload: () => void };
type Availability = MaterialAvailability[] | "error" | null;
type Summary = ConsumptionSummary | "error" | null;

const UNKNOWN = "—";

/** Necessário, disponível e falta de um material; sem o disponível lido, os dois ficam com o traço, nunca zero. */
function availableCells(required: string, unitCode: string, known: MaterialAvailability | undefined) {
  const text = aligned([required, known?.available, known?.shortage, known?.spared], unitCode);
  const rest = known
    ? [text(known.available), <Short key="short" quantity={known.shortage} text={text(known.shortage)} />]
    : [UNKNOWN, UNKNOWN];
  return { cells: [text(required), ...rest], spared: known?.spared && some(known.spared) ? text(known.spared) : "" };
}

const plannedColumns = ["Necessário", "Disponível", "Falta"];

/** Os materiais da ficha e do lote escolhidos na Nova OS, antes de criá-la. */
export function PreviewMaterials({ rows }: Readonly<{ rows: MaterialAvailability[] }>) {
  const lines = rows.map((m) => ({
    ...{ id: m.materialId, name: m.name, unitCode: m.unitCode, account: [] },
    ...availableCells(m.required, m.unitCode, m),
  }));
  return <MaterialTable columns={plannedColumns} lines={lines} />;
}

function plannedLine(order: Order, m: OrderMaterial, known: MaterialAvailability | undefined): MaterialLine {
  return {
    ...{ id: m.materialId, name: m.name, unitCode: m.unitCode, note: cutRounding(order, m) },
    ...availableCells(m.required, m.unitCode, known),
    account: [["Por " + perUnit(order), displayQuantity(m.perKit, m.unitCode)]],
  };
}

function Planned({ order, rows }: Readonly<{ order: Order; rows: Availability }>) {
  const known = (id: string) => (Array.isArray(rows) ? rows.find((r) => r.materialId === id) : undefined);
  return (
    <MaterialTable
      columns={plannedColumns}
      lines={order.materials.map((m) => plannedLine(order, m, known(m.materialId)))}
    />
  );
}

/** Na OS encerrada, com o Consumo já lido, cada material diz também a perda do encerramento e o devolvido. */
function Reserved({ order, progress, summary }: Readonly<{ order: Order; progress: Progress; summary: Summary }>) {
  if (progress.value === "error")
    return <ProductionError retry={progress.reload} part="as reservas e o consumo dos materiais" />;
  if (!progress.value) return <StatusLine>Consultando reservas…</StatusLine>;
  const ended = order.status === "closed" && summary && summary !== "error" ? summary : null;
  const lines = progress.value.materials.map((material) => {
    const line = order.materials.find((planned) => planned.materialId === material.materialId);
    return {
      material,
      perKit: line?.perKit,
      unit: perUnit(order),
      closed: ended ? closedMaterial(material, ended) : undefined,
      rounding: line && cutRounding(order, line),
    };
  });
  return <UsedMaterials lines={lines} />;
}

/** Antes da liberação mostra o necessário; depois, a reserva e o consumo apontado e, encerrada, o devolvido. */
export function OrderMaterials({
  order,
  progress,
  summary,
  rows,
}: Readonly<{ order: Order; progress: Progress; summary: Summary; rows: Availability }>) {
  const hasMaterials = order.materials.length > 0;
  return (
    <>
      <section aria-label="Materiais da ordem" className="order-materials">
        <h2>Materiais da ordem</h2>
        {!hasMaterials && <p>Esta ficha não exige reserva de material.</p>}
        {hasMaterials && order.status === "draft" && <Planned order={order} rows={rows} />}
        {hasMaterials && order.status !== "draft" && <Reserved order={order} progress={progress} summary={summary} />}
      </section>
      <section className="print-materials">
        <h2>Materiais da ficha</h2>
        <ul>
          {order.materials.map((m) => (
            <li key={m.materialId}>
              {m.name} · {displayQuantity(m.required, m.unitCode)} no lote
            </li>
          ))}
        </ul>
      </section>
    </>
  );
}
