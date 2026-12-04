import React from "react";
import { displayQuantity } from "../../shared/format/quantity";
import type { Execution } from "../domain/execution";
import type { Order } from "../domain/order";
import { MaterialTotals, ProductionError } from "./common";
import { StatusLine } from "../../shared/ui/StatusLine";

type Progress = { value: Execution | "error" | null; reload: () => void };

function Planned({ order }: Readonly<{ order: Order }>) {
  return order.materials.map((m) => (
    <div className="order-material" key={m.materialId}>
      <h3>{m.name}</h3>
      <dl>
        <div>
          <dt>Por kit</dt>
          <dd>{displayQuantity(m.perKit, m.unitCode)}</dd>
        </div>
        <div>
          <dt>Necessário para a OS</dt>
          <dd>{displayQuantity(m.required, m.unitCode)}</dd>
        </div>
      </dl>
    </div>
  ));
}

function Reserved({ order, progress }: Readonly<{ order: Order; progress: Progress }>) {
  if (progress.value === "error") return <ProductionError retry={progress.reload} />;
  if (!progress.value) return <StatusLine>Consultando reservas…</StatusLine>;
  return progress.value.materials.map((m) => (
    <MaterialTotals
      key={m.materialId}
      material={m}
      perKit={order.materials.find((line) => line.materialId === m.materialId)?.perKit}
    />
  ));
}

/** Antes da liberação mostra o necessário; depois, a reserva e o consumo apontado. */
export function OrderMaterials({ order, progress }: Readonly<{ order: Order; progress: Progress }>) {
  const hasMaterials = order.materials.length > 0;
  return (
    <>
      <section aria-label="Materiais da ordem" className="order-materials">
        <h2 className="order-label">Materiais da ordem</h2>
        {!hasMaterials && <p>Esta ficha não exige reserva de material.</p>}
        {order.status === "released" && hasMaterials ? (
          <Reserved order={order} progress={progress} />
        ) : (
          <Planned order={order} />
        )}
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
