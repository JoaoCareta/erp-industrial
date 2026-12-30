import React from "react";
import { displayQuantity, integerFormat } from "@erp/shared/format/quantity";
import { routes } from "@erp/shared/navigation/routes";
import { useRead } from "@erp/shared/reads/useRead";
import { useRows } from "@erp/shared/reads/useRows";
import { useApi, useNavigate, usePermission } from "@erp/shared/session/PlantSession";
import { productionPaths } from "../api";
import {
  isNegative,
  openOrderText,
  shortageText,
  stillMissing,
  intermediateProductOrders,
  type DraftShortage,
  type OpenOrder,
  type PublishedProduct,
} from "../domain/order";

type IntermediateProductLine = ReturnType<typeof intermediateProductOrders>[number];

/**
 * O atalho de um produto intermediário; com OS dele que ainda entrega, a faixa avisa de cada uma, com o link e quanto entrega, e o atalho
 * vira "Criar outra" pelo que falta depois delas; coberta a falta, o atalho some (dia na fábrica, A2-14 e R2-05).
 */
function IntermediateProductOrder({ line: m }: Readonly<{ line: IntermediateProductLine }>) {
  const navigate = useNavigate();
  const open = useRead<OpenOrder[]>(useApi(), productionPaths.open(m.materialId));
  const { rows: orders, problem } = useRows(open, "Não foi possível conferir as OS abertas de " + m.name + ".");
  if (open.value === null) return null;
  const lot = stillMissing(m.lot, orders);
  return (
    <li>
      <span>{m.name}</span>
      {orders.map((o) => (
        <button key={o.id} type="button" className="order-open-link" onClick={() => navigate(routes.order(o.id))}>
          {openOrderText(o, m.unitCode)}
        </button>
      ))}
      {problem}
      {!problem && lot > 0 && (
        <button type="button" onClick={() => navigate(routes.newOrder(m.materialId, lot))}>
          {`${orders.length ? "Criar outra OS" : "Criar OS"} de produto intermediário (${integerFormat.format(lot)} ${m.unitCode})`}
        </button>
      )}
    </li>
  );
}

/** Composição, 6.3: na falta de um produto intermediário com ficha publicada, o atalho para a OS dele, pela quantidade que falta. */
function IntermediateProductOrders({ items }: Readonly<{ items: DraftShortage[] }>) {
  const catalog = useRead<PublishedProduct[]>(useApi(), productionPaths.products);
  const { rows: published, problem } = useRows(catalog, "Não foi possível carregar as fichas publicadas.");
  const lines = intermediateProductOrders(items, published);
  if (!lines.length) return problem;
  return (
    <ul className="order-shortage-actions">
      {lines.map((m) => (
        <IntermediateProductOrder key={m.materialId} line={m} />
      ))}
    </ul>
  );
}

/**
 * O único aviso de falta da tela (composição, 5.5): os materiais que o saldo livre da fábrica não cobre; na OS ([actions]), com
 * o atalho do 6.3. O material com estoque negativo tem o aviso de que a entrada cobre primeiro o negativo, e o atalho soma essa
 * parte, antes e depois da liberação (terceiro dia, T2-10).
 */
export function ShortageNotice({ items, actions }: Readonly<{ items: DraftShortage[]; actions: boolean }>) {
  const canCreate = usePermission("production.create");
  if (!items.length) return null;
  const negative = items.filter(isNegative);
  return (
    <section aria-label="Faltam materiais" className="order-shortage no-print">
      <h2>Faltam materiais</h2>
      <p>{shortageText(items)}</p>
      {negative.map((m) => (
        <p key={m.materialId}>
          {"Estoque negativo de " + m.name + " (" + displayQuantity(m.available, m.unitCode) + "): "}a entrada cobre
          primeiro o negativo, antes de chegar à OS.
        </p>
      ))}
      {actions && canCreate && <IntermediateProductOrders items={items} />}
    </section>
  );
}
