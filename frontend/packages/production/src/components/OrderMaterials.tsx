import React from "react";
import { displayQuantity } from "@erp/shared/format/quantity";
import type { Execution } from "../domain/execution";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { productionPaths } from "../api";
import { missing, shortageText, type MaterialAvailability, type Order } from "../domain/order";
import { MaterialTotals, ProductionError } from "./common";
import { StatusLine } from "@erp/shared/ui/StatusLine";

type Progress = { value: Execution | "error" | null; reload: () => void };

type Availability = MaterialAvailability[] | "error" | null;

/** Aviso de falta (composição, 5.5): os materiais que o saldo livre da fábrica não cobre. */
export function ShortageAlert({ rows }: Readonly<{ rows: Availability }>) {
  const items = Array.isArray(rows) ? missing(rows) : [];
  if (!items.length) return null;
  return (
    <section aria-label="Faltam materiais" className="order-shortage">
      <h3>Faltam materiais</h3>
      <p>{shortageText(items)}</p>
    </section>
  );
}

function Planned({ order, rows }: Readonly<{ order: Order; rows: Availability }>) {
  return order.materials.map((m) => {
    const known = Array.isArray(rows) ? rows.find((r) => r.materialId === m.materialId) : undefined;
    return <PlannedMaterial key={m.materialId} material={m} known={known} />;
  });
}

function PlannedMaterial({
  material: m,
  known,
}: Readonly<{ material: Order["materials"][number]; known?: MaterialAvailability }>) {
  return (
    <div className="order-material">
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
        {known && (
          <>
            <div>
              <dt>Disponível</dt>
              <dd>{displayQuantity(known.available, m.unitCode)}</dd>
            </div>
            <div>
              <dt>Falta</dt>
              <dd>{displayQuantity(known.shortage, m.unitCode)}</dd>
            </div>
          </>
        )}
      </dl>
    </div>
  );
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
  const draft = order.status === "draft" && hasMaterials;
  const availability = useRead<MaterialAvailability[]>(useApi(), draft ? productionPaths.materials(order.id) : null);
  return (
    <>
      <section aria-label="Materiais da ordem" className="order-materials">
        <h2 className="order-label">Materiais da ordem</h2>
        {!hasMaterials && <p>Esta ficha não exige reserva de material.</p>}
        {draft && <ShortageAlert rows={availability.value} />}
        {order.status === "released" && hasMaterials ? (
          <Reserved order={order} progress={progress} />
        ) : (
          <Planned order={order} rows={availability.value} />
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
