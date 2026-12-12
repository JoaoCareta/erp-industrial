import React from "react";
import { displayQuantity, integerFormat } from "@erp/shared/format/quantity";
import { routes } from "@erp/shared/navigation/routes";
import type { Execution } from "../domain/execution";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useNavigate, usePermission } from "@erp/shared/session/PlantSession";
import { productionPaths } from "../api";
import {
  closedMaterial,
  cutRounding,
  missing,
  isNegative,
  openOrderText,
  perUnit,
  releasedShortages,
  shortageText,
  stillMissing,
  subproductOrders,
  type ConsumptionSummary,
  type MaterialAvailability,
  type DraftShortage,
  type OpenOrder,
  type Order,
  type PublishedProduct,
} from "../domain/order";
import { MaterialTotals, ProductionError } from "./common";
import { StatusLine } from "@erp/shared/ui/StatusLine";

type Progress = { value: Execution | "error" | null; reload: () => void };

type Availability = MaterialAvailability[] | "error" | null;

type SubproductLine = ReturnType<typeof subproductOrders>[number];

/**
 * O atalho de um subproduto; com OS dele que ainda entrega, a faixa avisa de cada uma, com o link e quanto entrega, e o atalho
 * vira "Criar outra" pelo que falta depois delas; coberta a falta, o atalho some (dia na fábrica, A2-14 e R2-05).
 */
function SubproductOrder({ line: m }: Readonly<{ line: SubproductLine }>) {
  const navigate = useNavigate();
  const open = useRead<OpenOrder[]>(useApi(), productionPaths.open(m.materialId));
  if (open.value === null) return null;
  const orders = Array.isArray(open.value) ? open.value : [];
  const lot = stillMissing(m.lot, orders);
  return (
    <li>
      <span>{m.name}</span>{" "}
      {orders.map((o) => (
        <button key={o.id} type="button" className="order-open-link" onClick={() => navigate(routes.order(o.id))}>
          {openOrderText(o, m.unitCode)}
        </button>
      ))}{" "}
      {lot > 0 && (
        <button type="button" className="order-action" onClick={() => navigate(routes.newOrder(m.materialId, lot))}>
          {`${orders.length ? "Criar outra OS" : "Criar OS"} de subproduto (${integerFormat.format(lot)} ${m.unitCode})`}
        </button>
      )}
    </li>
  );
}

/** Composição, 6.3: na falta de um subproduto com ficha publicada, o atalho para a OS dele, pela quantidade que falta. */
function SubproductOrders({ items }: Readonly<{ items: DraftShortage[] }>) {
  const catalog = useRead<PublishedProduct[]>(useApi(), productionPaths.products);
  const lines = Array.isArray(catalog.value) ? subproductOrders(items, catalog.value) : [];
  if (!lines.length) return null;
  return (
    <ul className="order-shortage-actions">
      {lines.map((m) => (
        <SubproductOrder key={m.materialId} line={m} />
      ))}
    </ul>
  );
}

/**
 * Aviso de falta (composição, 5.5): os materiais que o saldo livre da fábrica não cobre; na OS, com o atalho do 6.3. O material
 * com estoque negativo tem o aviso de que a entrada cobre primeiro o negativo, e o atalho soma essa parte, antes e depois da
 * liberação (terceiro dia, T2-10).
 */
function ShortageNotice({ items, actions }: Readonly<{ items: DraftShortage[]; actions: boolean }>) {
  const canCreate = usePermission("production.create");
  if (!items.length) return null;
  const negative = items.filter(isNegative);
  return (
    <section aria-label="Faltam materiais" className="order-shortage">
      <h3>Faltam materiais</h3>
      <p>{shortageText(items)}</p>
      {negative.map((m) => (
        <p key={m.materialId}>
          {"Estoque negativo de " + m.name + " (" + displayQuantity(m.available, m.unitCode) + "): "}a entrada cobre
          primeiro o negativo, antes de chegar à OS.
        </p>
      ))}
      {actions && canCreate && <SubproductOrders items={items} />}
    </section>
  );
}

/** A falta gravada na liberação, com o disponível de agora: o negativo segue somado, como no rascunho (terceiro dia, T2-10). */
function ReleasedShortage({ shortages, orderId }: Readonly<{ shortages: DraftShortage[]; orderId: string }>) {
  const rows = useRead<MaterialAvailability[]>(useApi(), shortages.length ? productionPaths.materials(orderId) : null);
  if (rows.value === null) return null;
  return <ShortageNotice items={releasedShortages(shortages, rows.value)} actions />;
}

/** O aviso antes de criar a OS, sem o atalho: a OS ainda não existe. */
export function ShortageAlert({ rows }: Readonly<{ rows: Availability }>) {
  return <ShortageNotice items={Array.isArray(rows) ? missing(rows) : []} actions={false} />;
}

function Planned({ order, rows }: Readonly<{ order: Order; rows: Availability }>) {
  return order.materials.map((m) => {
    const known = Array.isArray(rows) ? rows.find((r) => r.materialId === m.materialId) : undefined;
    return (
      <PlannedMaterial
        key={m.materialId}
        material={m}
        known={known}
        unit={perUnit(order)}
        rounding={cutRounding(order, m)}
      />
    );
  });
}

type PlannedProps = {
  material: Order["materials"][number];
  known?: MaterialAvailability;
  unit: string;
  rounding?: string;
};

function PlannedMaterial({ material: m, known, unit, rounding }: Readonly<PlannedProps>) {
  return (
    <div className="order-material">
      <h3>{m.name}</h3>
      <dl>
        <div>
          <dt>{"Por " + unit}</dt>
          <dd>{displayQuantity(m.perKit, m.unitCode)}</dd>
        </div>
        <div>
          <dt>Necessário para a OS</dt>
          <dd>{displayQuantity(m.required, m.unitCode)}</dd>
        </div>
        {known && (
          <>
            {known.spared && /[1-9]/.test(known.spared) && (
              <div>
                <dt>Poupado pelas peças do estoque</dt>
                <dd>{displayQuantity(known.spared, m.unitCode)}</dd>
              </div>
            )}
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
      {rounding && <p className="order-material-note">{rounding}</p>}
    </div>
  );
}

type Summary = ConsumptionSummary | "error" | null;

/** Na OS encerrada, com o Consumo já lido, cada material diz também a perda do encerramento e o devolvido. */
function Reserved({ order, progress, summary }: Readonly<{ order: Order; progress: Progress; summary: Summary }>) {
  if (progress.value === "error") return <ProductionError retry={progress.reload} />;
  if (!progress.value) return <StatusLine>Consultando reservas…</StatusLine>;
  const ended = order.status === "closed" && summary && summary !== "error" ? summary : null;
  return progress.value.materials.map((m) => {
    const line = order.materials.find((planned) => planned.materialId === m.materialId);
    return (
      <MaterialTotals
        key={m.materialId}
        material={m}
        perKit={line?.perKit}
        unit={perUnit(order)}
        closed={ended ? closedMaterial(m, ended) : undefined}
        rounding={line && cutRounding(order, line)}
      />
    );
  });
}

/** Antes da liberação mostra o necessário; depois, a reserva e o consumo apontado e, encerrada, o devolvido. */
export function OrderMaterials({
  order,
  progress,
  summary,
}: Readonly<{ order: Order; progress: Progress; summary: Summary }>) {
  const hasMaterials = order.materials.length > 0;
  const draft = order.status === "draft" && hasMaterials;
  const availability = useRead<MaterialAvailability[]>(useApi(), draft ? productionPaths.materials(order.id) : null);
  return (
    <>
      <section aria-label="Materiais da ordem" className="order-materials">
        <h2 className="order-label">Materiais da ordem</h2>
        {!hasMaterials && <p>Esta ficha não exige reserva de material.</p>}
        {draft && Array.isArray(availability.value) && <ShortageNotice items={missing(availability.value)} actions />}
        {order.status === "released" && <ReleasedShortage shortages={order.shortages ?? []} orderId={order.id} />}
        {order.status !== "draft" && hasMaterials ? (
          <Reserved order={order} progress={progress} summary={summary} />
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
