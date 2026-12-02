import React, { type ReactNode } from "react";
import { OperationalGrants, TeamRoster } from "../access";
import { PriceSimulation } from "../costs";
import { ShiftDashboard } from "../dashboard";
import { EngineeringPage } from "../engineering";
import { OutsourcingPage } from "../outsourcing";
import { PlanningPage } from "../planning";
import { KanbanBoard, NewOrder, OrderDetail, OrderList } from "../production";
import { PurchasesPage } from "../purchasing";
import { SalesPage } from "../sales";
import { StockPage } from "../stock";
import type { Page, Route } from "../shared/navigation/routes";

type Screens = { [P in Page]: (route: Extract<Route, { page: P }>) => ReactNode };

/** Uma rota, uma tela. Os parâmetros da URL chegam tipados como propriedades. */
const screens: Screens = {
  team: () => (
    <section aria-label="Consulta de equipe">
      <TeamRoster />
    </section>
  ),
  access: () => <OperationalGrants />,
  dashboard: () => <ShiftDashboard />,
  costs: () => <PriceSimulation />,
  planning: ({ productId, version }) => (
    <PlanningPage sheet={productId && version ? { productId, version } : undefined} />
  ),
  outsourcing: ({ lotId }) => <OutsourcingPage lotId={lotId} />,
  purchases: ({ purchaseId }) => <PurchasesPage purchaseId={purchaseId} />,
  sales: ({ saleId, dispatchId }) => <SalesPage saleId={saleId} dispatchId={dispatchId} />,
  engineering: () => <EngineeringPage />,
  stock: ({ materialId }) => <StockPage materialId={materialId} />,
  kanban: ({ orderId, stage }) => <KanbanBoard orderId={orderId} stage={stage} />,
  orders: () => <OrderList />,
  newOrder: () => <NewOrder />,
  order: ({ orderId }) => <OrderDetail key={orderId} orderId={orderId} />,
};

export function PageContent({ route }: { route: Route }) {
  const render = screens[route.page] as (route: Route) => ReactNode;
  return render(route);
}
