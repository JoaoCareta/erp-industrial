import type { Page, Route } from "@erp/shared/navigation/routes";
import type { Action, Plant } from "@erp/shared/session/PlantSession";
import { itemAt } from "@erp/shared/domain/itemAt";

/**
 * Entrada do menu: rótulo da tela, a concessão operacional exigida (`action`) e, numa unidade com
 * administração de usuários, a ação do perfil (`managed`). `sectors`: só aparece com algum setor para consultar.
 * A ordem é a do menu.
 */
type Entry = { page: Page; label: string; group: Group; action?: Action; managed?: Action; sectors?: true };

/** Os grupos do menu, na ordem de uso: a produção primeiro. */
export const menuGroups = ["Produção", "Comercial", "Cadastro e gestão"] as const;
type Group = (typeof menuGroups)[number];

const production: Omit<Entry, "group">[] = [
  { page: "dashboard", label: "Painel do turno", action: "dashboard.read", managed: "dashboard.read" },
  { page: "kanban", label: "Kanban", action: "production.read", managed: "board.open" },
  { page: "orders", label: "Ordens de produção", action: "production.read", managed: "orders.open" },
  { page: "stock", label: "Estoque", action: "stock.read", managed: "stock.unit" },
  { page: "planning", label: "Planejamento", action: "planning.read", managed: "planning.unit" },
];
const commercial: Omit<Entry, "group">[] = [
  { page: "purchases", label: "Compras", action: "purchases.read", managed: "purchases.unit" },
  { page: "sales", label: "Vendas", action: "sales.read", managed: "sales.unit" },
  { page: "outsourcing", label: "Terceiros", action: "outsourcing.read", managed: "outsourcing.unit" },
  { page: "costs", label: "Custos e preços", action: "costs.read", managed: "costs.unit" },
];
const management: Omit<Entry, "group">[] = [
  { page: "engineering", label: "Engenharia", action: "engineering.read", managed: "engineering.unit" },
  // A conta antiga não tem concessão de Produtividade: nela, só o administrador a alcança.
  { page: "productivity", label: "Produtividade", action: "access.operations", managed: "productivity.open" },
  { page: "team", label: "Pessoas do setor", managed: "team.open", sectors: true },
  { page: "access", label: "Permissões", action: "access.operations", managed: "access.operations" },
];

const grouped = [production, commercial, management];
export const menu: Entry[] = menuGroups.flatMap((group, at) =>
  itemAt(grouped, at).map((entry) => ({ ...entry, group })),
);

/** As telas de uma OS pertencem ao item "Ordens de produção". */
export function menuPage(route: Route): Page {
  return route.page === "order" || route.page === "newOrder" ? "orders" : route.page;
}

function visible(entry: Entry, plant: Plant): boolean {
  if (entry.sectors && plant.sectors.length === 0) return false;
  if (plant.managed) return !entry.managed || plant.actions.includes(entry.managed);
  return !entry.action || plant.actions.includes(entry.action);
}

export function visibleMenu(plant: Plant): Entry[] {
  return menu.filter((entry) => visible(entry, plant));
}

/**
 * Uma rota sem permissão na unidade volta à primeira tela liberada, inclusive após revogação ou troca de
 * unidade. `null` quando nenhum módulo está liberado. A nova OS exige também criar OS, como o botão "Nova OS"; a conta
 * gerenciada recebe a ação antiga equivalente.
 */
export function allowedRoute(route: Route, plant: Plant): Route | null {
  const entries = visibleMenu(plant);
  const creates = route.page !== "newOrder" || plant.actions.includes("production.create");
  if (creates && entries.some((entry) => entry.page === menuPage(route))) return route;
  return entries[0] ? ({ page: entries[0].page } as Route) : null;
}

/** O nome da tela pedida, para dizer a que a pessoa não tem acesso. */
export const pageLabel = (route: Route): string =>
  route.page === "newOrder" ? "Nova OS" : (menu.find((entry) => entry.page === menuPage(route))?.label ?? "esta tela");
