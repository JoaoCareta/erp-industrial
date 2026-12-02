import type { Page, Route } from "../shared/navigation/routes";
import type { Action, Plant } from "../shared/session/PlantSession";

/** Entrada do menu: rótulo da tela e a ação exigida para vê-la. A ordem é a do menu. */
type Entry = { page: Page; label: string; action?: Action };

export const menu: Entry[] = [
  { page: "team", label: "Equipe" },
  { page: "access", label: "Permissões", action: "access.operations" },
  { page: "dashboard", label: "Painel do turno", action: "dashboard.read" },
  { page: "costs", label: "Custos e preços", action: "costs.read" },
  { page: "planning", label: "Planejamento", action: "planning.read" },
  { page: "outsourcing", label: "Terceiros", action: "outsourcing.read" },
  { page: "purchases", label: "Compras", action: "purchases.read" },
  { page: "sales", label: "Vendas", action: "sales.read" },
  { page: "engineering", label: "Engenharia", action: "engineering.read" },
  { page: "stock", label: "Estoque", action: "stock.read" },
  { page: "kanban", label: "Kanban", action: "production.read" },
  { page: "orders", label: "Ordens de produção", action: "production.read" },
];

/** As telas de uma OS pertencem ao item "Ordens de produção". */
export function menuPage(route: Route): Page {
  return route.page === "order" || route.page === "newOrder" ? "orders" : route.page;
}

export function visibleMenu(plant: Plant): Entry[] {
  return menu.filter((entry) => !entry.action || plant.actions.includes(entry.action));
}

/** Uma rota sem permissão na unidade volta à Equipe, inclusive após revogação ou troca de unidade. */
export function allowedRoute(route: Route, plant: Plant): Route {
  const entry = menu.find((item) => item.page === menuPage(route));
  return !entry?.action || plant.actions.includes(entry.action) ? route : { page: "team" };
}
