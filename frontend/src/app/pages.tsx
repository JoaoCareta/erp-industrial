import React, { type ReactNode } from "react";
import { OperationalGrants, TeamRoster, UserAdministration } from "../access";
import { PriceSimulation, type PreparedSale } from "../costs";
import { ShiftDashboard } from "../dashboard";
import { EngineeringPage } from "../engineering";
import { OutsourcingPage } from "../outsourcing";
import { PlanningPage } from "../planning";
import { KanbanBoard, NewOrder, OrderDetail, OrderList } from "../production";
import { PurchasesPage } from "../purchasing";
import { SalesPage } from "../sales";
import { StockPage } from "../stock";
import type { Page, Route } from "../shared/navigation/routes";
import { allows, usePlantSession } from "../shared/session/PlantSession";

/** Venda preparada em Custos e preços: `prepare` abre Vendas com ela, `consume` a descarta após o registro. */
export type SaleDraft = {
  draft?: PreparedSale;
  prepare: (draft: PreparedSale) => void;
  consume: () => void;
};

type Screens = { [P in Page]: (route: Extract<Route, { page: P }>, sale: SaleDraft) => ReactNode };

/** Com administração de usuários, `admin.open` troca as concessões operacionais pelo cadastro de pessoas e equipes. */
function AccessPage() {
  const { plant } = usePlantSession();
  return plant.actions.includes("admin.open") ? <UserAdministration /> : <OperationalGrants />;
}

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
  access: () => <AccessPage />,
  dashboard: () => <ShiftDashboard />,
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
  newOrder: () => <NewOrder />,
  order: ({ orderId }) => <OrderDetail key={orderId} orderId={orderId} />,
};

export function PageContent({ route, sale }: { route: Route; sale: SaleDraft }) {
  const render = screens[route.page] as (route: Route, sale: SaleDraft) => ReactNode;
  return render(route, sale);
}
