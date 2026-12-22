import React from "react";
import { orderNumber } from "@erp/production";
import { displayInteger, displayQuantity } from "@erp/shared/format/quantity";
import { routes, stageFilter, stageLabel } from "@erp/shared/navigation/routes";
import { useNavigate, usePlantSession } from "@erp/shared/session/PlantSession";
import { LiveValue } from "@erp/shared/ui/LiveValue";
import { DataTable } from "@erp/shared/ui/DataTable";
import { dashboardAccess } from "../domain/access";
import { plural } from "../domain/indicators";
import type { AssemblyCapacity } from "../domain/capacity";
import { mergeStages, type Stage } from "../domain/stages";
import { AssemblyList } from "./AssemblyList";
import { SnapshotBlock } from "./SnapshotBlock";

type StockAlert = { materialId: string; name: string; unitCode: string; free: string; orderNumber: number | null };
type Lot = { shipmentId: string; lotNumber: number; orderNumber: number; quantity: number; pending: number };
type Service = { partner: string; unit: string; openLots: number; pending: number; lots: Lot[] };

/** O que falta é o livre negativo sem o sinal, na unidade do material. */
function StockAlerts({ rows }: Readonly<{ rows: StockAlert[] }>) {
  const navigate = useNavigate();
  return (
    <DataTable
      columns={["Material", "OS da última baixa", "Falta"]}
      rows={rows.map((a) => ({
        id: a.materialId,
        cells: [
          <button key="material" onClick={() => navigate(routes.stockMaterial(a.materialId))}>
            {a.name}
          </button>,
          a.orderNumber === null ? "—" : orderNumber(a.orderNumber),
          <LiveValue key="short">{displayQuantity(a.free.replace(/^-/, ""), a.unitCode)}</LiveValue>,
        ],
      }))}
    />
  );
}

/** O saldo negativo da etapa tem cor de falta e diz por quê; o nome da etapa abre os cartões dela no Kanban. */
function StageQuantity({ quantity }: Readonly<{ quantity: string }>) {
  if (!quantity.startsWith("-")) return <LiveValue>{displayInteger(quantity)}</LiveValue>;
  return (
    <span className="is-short">
      <LiveValue>{displayInteger(quantity)}</LiveValue>
      <small>apontado além do disponível</small>
    </span>
  );
}

function Stages({ rows }: Readonly<{ rows: Stage[] }>) {
  const navigate = useNavigate();
  return (
    <DataTable
      columns={["Etapa", "Cartões", "Peças"]}
      rows={mergeStages(rows).map((s) => ({
        id: JSON.stringify([s.stage, !!s.product]),
        cells: [
          <button key="stage" onClick={() => navigate(routes.kanban({ stage: stageFilter(s.stage, s.product) }))}>
            {s.stage === null ? "Concluídas" : stageLabel(s.stage, s.product)}
          </button>,
          <LiveValue key="cards">{String(s.cardCount)}</LiveValue>,
          <StageQuantity key="quantity" quantity={s.quantity} />,
        ],
      }))}
    />
  );
}

function Services({ rows }: Readonly<{ rows: Service[] }>) {
  const navigate = useNavigate();
  return (
    <DataTable
      columns={["Terceiro e lotes", "Lotes abertos", "A entregar"]}
      rows={rows.map((r) => ({
        id: JSON.stringify([r.partner, r.unit]),
        cells: [
          <details key="lots">
            <summary>{r.partner}</summary>
            <ul>
              {r.lots.map((l) => (
                <li key={l.shipmentId}>
                  <button onClick={() => navigate(routes.outsourcingLot(l.shipmentId))}>
                    Lote {l.lotNumber} · {orderNumber(l.orderNumber)}
                  </button>
                  <small>
                    {l.pending} de {plural(l.quantity, r.unit)} a entregar
                  </small>
                </li>
              ))}
            </ul>
          </details>,
          <LiveValue key="lots">{String(r.openLots)}</LiveValue>,
          <LiveValue key="pending">{plural(r.pending, r.unit)}</LiveValue>,
        ],
      }))}
    />
  );
}

type Props = { refresh: number; onRead: (asOf: string) => void };

/** Situação atual da fábrica; cada bloco aparece só com as leituras que ele exige. */
export function CurrentSituation(props: Readonly<Props>) {
  const { plant } = usePlantSession();
  const can = dashboardAccess(plant).canRead;
  return (
    <div className="shift-grid">
      <div className="shift-stack">
        {can("stock.read") && (
          <SnapshotBlock<StockAlert>
            {...props}
            title="Estoque negativo"
            source="stock-alerts"
            empty="0 materiais com estoque negativo."
            quiet
          >
            {(rows) => <StockAlerts rows={rows} />}
          </SnapshotBlock>
        )}
        {can("outsourcing.read") && (
          <SnapshotBlock<Service>
            {...props}
            title="Serviços de terceiros"
            source="outsourcing"
            empty="0 lotes em aberto."
          >
            {(rows) => <Services rows={rows} />}
          </SnapshotBlock>
        )}
      </div>
      {can("production.read") && (
        <SnapshotBlock<Stage>
          {...props}
          title="Produção por etapa"
          source="stages"
          empty="0 etapas com ordens liberadas."
        >
          {(rows) => <Stages rows={rows} />}
        </SnapshotBlock>
      )}
      {can("planning.read") && (
        <SnapshotBlock<AssemblyCapacity>
          {...props}
          title="Capacidade de montagem"
          source="assembly"
          empty="0 fichas de montagem."
        >
          {(rows) => <AssemblyList rows={rows} />}
        </SnapshotBlock>
      )}
    </div>
  );
}
