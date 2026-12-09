import React from "react";
import { orderNumber } from "@erp/production";
import { displayInteger, displayQuantity } from "@erp/shared/format/quantity";
import { routes, stageFilter, stageLabel } from "@erp/shared/navigation/routes";
import { useNavigate, usePlantSession } from "@erp/shared/session/PlantSession";
import { DataTable } from "@erp/shared/ui/DataTable";
import { dashboardAccess } from "../domain/access";
import { plural } from "../domain/indicators";
import { AssemblyProduct, type AssemblyCapacity } from "./AssemblyProduct";
import { SnapshotBlock } from "./SnapshotBlock";

type Material = {
  materialId: string;
  name: string;
  unit: string;
  physical: string;
  reserved: string;
  available: string;
  consumed: string;
};
/** `product`: coluna do roteiro do produto, depois das colunas das peças. */
type Stage = { stage: string | null; product?: boolean; cardCount: number; quantity: string };
type StockAlert = { materialId: string; name: string; unitCode: string; free: string; orderNumber: number | null };
type Lot = { shipmentId: string; lotNumber: number; orderNumber: number; quantity: number; pending: number };
type Service = { partner: string; unit: string; openLots: number; pending: number; lots: Lot[] };

function Materials({ rows }: Readonly<{ rows: Material[] }>) {
  const navigate = useNavigate();
  return (
    <DataTable
      columns={["Material", "Físico", "Reservado", "Livre", "Consumo em 168 h"]}
      rows={rows.map((m) => ({
        id: m.materialId,
        cells: [
          <button key="material" onClick={() => navigate(routes.stockMaterial(m.materialId))}>
            {m.name}
          </button>,
          ...[m.physical, m.reserved, m.available, m.consumed].map((n) => displayQuantity(n, m.unit)),
        ],
      }))}
    />
  );
}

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
          displayQuantity(a.free.replace(/^-/, ""), a.unitCode),
        ],
      }))}
    />
  );
}

function Stages({ rows }: Readonly<{ rows: Stage[] }>) {
  const navigate = useNavigate();
  return (
    <DataTable
      columns={["Etapa", "Cartões", "Peças"]}
      rows={rows.map((s) => ({
        id: JSON.stringify([s.stage, !!s.product]),
        cells: [
          <button key="stage" onClick={() => navigate(routes.kanban({ stage: stageFilter(s.stage, s.product) }))}>
            {s.stage === null ? "Concluídas" : stageLabel(s.stage, s.product)}
          </button>,
          s.cardCount,
          displayInteger(s.quantity),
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
          r.openLots,
          plural(r.pending, r.unit),
        ],
      }))}
    />
  );
}

/** Situação atual da fábrica; cada bloco aparece só com as leituras que ele exige. */
export function CurrentSituation({ refresh }: Readonly<{ refresh: number }>) {
  const { plant } = usePlantSession();
  const can = dashboardAccess(plant).canRead;
  return (
    <div className="shift-grid">
      {can("planning.read") && can("stock.read") && (
        <SnapshotBlock<Material>
          refresh={refresh}
          title="Materiais a repor"
          source="materials"
          empty="0 materiais a repor."
        >
          {(rows) => <Materials rows={rows} />}
        </SnapshotBlock>
      )}
      {can("stock.read") && (
        <SnapshotBlock<StockAlert>
          refresh={refresh}
          title="Estoque negativo"
          source="stock-alerts"
          empty="0 materiais com estoque negativo."
          quiet
        >
          {(rows) => <StockAlerts rows={rows} />}
        </SnapshotBlock>
      )}
      {can("production.read") && (
        <SnapshotBlock<Stage>
          refresh={refresh}
          title="Produção por etapa"
          source="stages"
          empty="0 etapas com ordens liberadas."
        >
          {(rows) => <Stages rows={rows} />}
        </SnapshotBlock>
      )}
      {can("planning.read") && (
        <SnapshotBlock<AssemblyCapacity>
          refresh={refresh}
          title="Capacidade de montagem"
          source="assembly"
          empty="0 fichas de montagem."
        >
          {(rows) => (
            <>
              {rows.map((row) => (
                <AssemblyProduct key={row.productId + "|" + row.version} row={row} />
              ))}
              <p className="shift-note">Cada capacidade considera o uso do estoque livre pelo produto selecionado.</p>
            </>
          )}
        </SnapshotBlock>
      )}
      {can("outsourcing.read") && (
        <SnapshotBlock<Service>
          refresh={refresh}
          title="Serviços de terceiros"
          source="outsourcing"
          empty="0 lotes em aberto."
        >
          {(rows) => <Services rows={rows} />}
        </SnapshotBlock>
      )}
    </div>
  );
}
