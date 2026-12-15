import React, { type ReactNode } from "react";
import { TeamRoster, UserAdministration } from "@erp/access";
import { PriceSimulation, type PreparedSale } from "@erp/costs";
import { ShiftDashboard } from "@erp/dashboard";
import { EngineeringPage } from "@erp/engineering";
import { OutsourcingPage } from "@erp/outsourcing";
import { PlanningPage } from "@erp/planning";
import { KanbanBoard, NewOrder, OrderDetail, OrderList } from "@erp/production";
import { ProductivityPage } from "@erp/productivity";
import { PurchasesPage } from "@erp/purchasing";
import { SalesPage } from "@erp/sales";
import { StockPage } from "@erp/stock";
import type { Page, Route } from "@erp/shared/navigation/routes";
import { allows, usePlantSession } from "@erp/shared/session/PlantSession";

/** Venda preparada em Custos e preços: `prepare` abre Vendas com ela, `consume` a descarta após o registro. */
export type SaleDraft = {
  draft?: PreparedSale;
  prepare: (draft: PreparedSale) => void;
  consume: () => void;
};

type Screens = { [P in Page]: (route: Extract<Route, { page: P }>, sale: SaleDraft) => ReactNode };

/** Simular exige `costs.simulate.unit` só com perfil; preparar a venda exige registrar e consultar vendas. */
function CostsPage({ sale }: Readonly<{ sale: SaleDraft }>) {
  const { plant } = usePlantSession();
  const canSell = allows(plant, "sales.write.unit", "sales.write") && allows(plant, "sales.unit", "sales.read");
  return (
    <PriceSimulation
      canManage={allows(plant, "costs.write.unit", "costs.write")}
      canSimulate={!plant.managed || plant.actions.includes("costs.simulate.unit")}
      onPrepareSale={canSell ? sale.prepare : undefined}
    />
  );
}

/** Uma rota, uma tela. Os parâmetros da URL chegam tipados como propriedades. */
const screens: Screens = {
  team: () => (
    <section aria-label="Consulta de equipe">
      <TeamRoster />
    </section>
  ),
  access: () => <UserAdministration />,
  dashboard: () => <ShiftDashboard />,
  productivity: () => <ProductivityPage />,
  costs: (_, sale) => <CostsPage sale={sale} />,
  planning: ({ productId, version }) => (
    <PlanningPage sheet={productId && version ? { productId, version } : undefined} />
  ),
  outsourcing: ({ lotId }) => <OutsourcingPage lotId={lotId} />,
  purchases: ({ purchaseId }) => <PurchasesPage purchaseId={purchaseId} />,
  sales: ({ saleId, dispatchId }, sale) => (
    <SalesPage saleId={saleId} dispatchId={dispatchId} initialDraft={sale.draft} onDraftConsumed={sale.consume} />
  ),
  engineering: () => <EngineeringPage />,
  stock: ({ materialId }) => <StockPage materialId={materialId} />,
  kanban: ({ orderId, stage }) => <KanbanBoard orderId={orderId} stage={stage} />,
  orders: () => <OrderList />,
  newOrder: ({ productId, quantity }) => (
    <NewOrder key={productId} start={productId && quantity ? { productId, quantity } : undefined} />
  ),
  order: ({ orderId }) => <OrderDetail key={orderId} orderId={orderId} />,
};

export function PageContent({ route, sale }: { route: Route; sale: SaleDraft }) {
  const render = screens[route.page] as (route: Route, sale: SaleDraft) => ReactNode;
  return render(route, sale);
}
