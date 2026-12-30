import React, { Component, lazy, Suspense, type ComponentType, type ReactNode } from "react";
import type { PreparedSale } from "@erp/costs";
import type { Page, Route } from "@erp/shared/navigation/routes";
import { allows, usePlantSession } from "@erp/shared/session/PlantSession";
import { ReadError } from "@erp/shared/ui/ReadError";
import { Loading } from "@erp/shared/ui/Loading";

/** A tela não abriu: o módulo não baixou (sem rede, ou versão nova no ar com a aba antiga aberta) ou ela falhou ao desenhar. */
const NotLoaded = () => (
  <ReadError
    message="Não foi possível abrir a tela. Confira a rede e tente de novo."
    retry={() => window.location.reload()}
  />
);

/**
 * Segura o erro de desenho de uma tela, que sem isto apagaria a página inteira: o menu e o "Sair" continuam. Trocar de tela
 * recomeça, porque o conteúdo é remontado a cada uma (a `key` do `<main>`).
 */
class ScreenBoundary extends Component<Readonly<{ children: ReactNode }>, { failed: boolean }> {
  override state = { failed: false };
  static getDerivedStateFromError() {
    return { failed: true };
  }
  override render() {
    return this.state.failed ? <NotLoaded /> : this.props.children;
  }
}

/** Cada módulo só é baixado quando a tela dele abre: [pick] escolhe o componente do pacote. */
const page = <M, P>(load: () => Promise<M>, pick: (module: M) => ComponentType<P>) =>
  lazy(async () => ({ default: await load().then(pick, (): ComponentType<P> => NotLoaded) }));

const access = () => import("@erp/access");
const production = () => import("@erp/production");
const TeamRoster = page(access, (m) => m.TeamRoster);
const UserAdministration = page(access, (m) => m.UserAdministration);
const PriceSimulation = page(
  () => import("@erp/costs"),
  (m) => m.PriceSimulation,
);
const ShiftDashboard = page(
  () => import("@erp/dashboard"),
  (m) => m.ShiftDashboard,
);
const EngineeringPage = page(
  () => import("@erp/engineering"),
  (m) => m.EngineeringPage,
);
const OutsourcingPage = page(
  () => import("@erp/outsourcing"),
  (m) => m.OutsourcingPage,
);
const PlanningPage = page(
  () => import("@erp/planning"),
  (m) => m.PlanningPage,
);
const KanbanBoard = page(production, (m) => m.KanbanBoard);
const NewOrder = page(production, (m) => m.NewOrder);
const OrderDetail = page(production, (m) => m.OrderDetail);
const OrderList = page(production, (m) => m.OrderList);
const ProductivityPage = page(
  () => import("@erp/productivity"),
  (m) => m.ProductivityPage,
);
const PurchasesPage = page(
  () => import("@erp/purchasing"),
  (m) => m.PurchasesPage,
);
const SalesPage = page(
  () => import("@erp/sales"),
  (m) => m.SalesPage,
);
const StockPage = page(
  () => import("@erp/stock"),
  (m) => m.StockPage,
);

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
    <section aria-label="Consulta de pessoas do setor">
      <TeamRoster />
    </section>
  ),
  access: ({ tab }) => <UserAdministration key={tab} tab={tab} />,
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
  engineering: ({ sheet, itemId }) => <EngineeringPage sheet={sheet} itemId={itemId} />,
  stock: ({ materialId }) => <StockPage materialId={materialId} />,
  kanban: ({ orderId, stage }) => <KanbanBoard orderId={orderId} stage={stage} />,
  orders: () => <OrderList />,
  newOrder: ({ productId, quantity }) => (
    <NewOrder key={productId} start={productId && quantity ? { productId, quantity } : undefined} />
  ),
  order: ({ orderId }) => <OrderDetail key={orderId} orderId={orderId} />,
};

export function PageContent({ route, sale }: Readonly<{ route: Route; sale: SaleDraft }>) {
  const render = screens[route.page] as (route: Route, sale: SaleDraft) => ReactNode;
  return (
    <ScreenBoundary>
      <Suspense fallback={<Loading>Abrindo a tela…</Loading>}>{render(route, sale)}</Suspense>
    </ScreenBoundary>
  );
}
