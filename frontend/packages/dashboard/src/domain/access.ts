import type { Action, Plant } from "@erp/shared/session/PlantSession";
import { eventGroups } from "./indicators";

type Access = Pick<Plant, "actions" | "managed">;

/** Blocos do painel numa unidade `managed`: a leitura da fábrica inteira e o nome antigo que a tela consulta. */
const UNIT_SOURCES: [Action, Action][] = [
  ["planning.unit", "planning.read"],
  ["stock.unit", "stock.read"],
  ["outsourcing.unit", "outsourcing.read"],
];

/** Indicadores de Gestão: a leitura antiga, a da fábrica inteira e o dado financeiro do perfil que cada um exige. */
const METRICS = {
  sales: { read: "sales.read", unit: "sales.unit", field: "dashboard.data.prices" },
  outsourcing: { read: "outsourcing.read", unit: "outsourcing.unit", field: "dashboard.data.costs" },
} as const satisfies Record<string, { read: Action; unit: Action; field: Action }>;

/**
 * Leituras do painel. Sem administração de usuários valem as concessões operacionais. Numa unidade
 * `managed`, o painel inteiro exige `dashboard.unit`; sem ele restam só os blocos do Kanban (`board.open`).
 * Valores de Gestão exigem também o dado financeiro do perfil (`dashboard.data.prices` ou `.costs`).
 */
export function dashboardAccess({ actions, managed }: Access) {
  const can = (action: Action) => actions.includes(action);
  const whole = !managed || can("dashboard.unit");
  const unit = (action: Action) => whole && can(action);
  const sources: Action[] = managed
    ? [
        ...(can("board.open") ? (["production.read"] as const) : []),
        ...UNIT_SOURCES.filter(([wide]) => unit(wide)).map(([, read]) => read),
      ]
    : actions;
  const metrics = (Object.keys(METRICS) as (keyof typeof METRICS)[]).filter((key) => {
    const metric = METRICS[key];
    return can("dashboard.management") && can(metric.read) && (!managed || (unit(metric.unit) && can(metric.field)));
  });
  function showKind(kind: string): boolean {
    if (!managed) {
      const action = eventGroups.find((group) => group.kind === kind)?.action;
      return action !== undefined && can(action);
    }
    if (kind === "stage") return can("board.open");
    if (kind === "purchase") return unit("purchases.unit") && can("dashboard.data.prices");
    return unit(kind === "sale" ? "sales.unit" : "orders.unit");
  }
  return {
    whole,
    metrics,
    showKind,
    canRead: (action: Action) => sources.includes(action),
    periodNotice: periodNotice(eventGroups.some((group) => showKind(group.kind)) || metrics.length > 0, () =>
      Boolean(managed && unit("purchases.unit") && !can("dashboard.data.prices")),
    ),
  };
}

/**
 * O aviso no lugar dos movimentos do período quando o perfil não vê nenhum deles nem a Gestão (Dia na fábrica, A1-44): sem
 * ele, a tela mostrava só as datas e o fuso. Quem tem Compras sem o campo de preços do Painel fica sabendo o que falta.
 */
function periodNotice(anyShown: boolean, purchasesWithoutPrices: () => boolean): string | null {
  if (anyShown) return null;
  const notice = "Nenhum movimento do período está liberado para o seu perfil.";
  return purchasesWithoutPrices()
    ? notice + ' As compras aparecem com "Preços e valores comerciais" do Painel do turno liberado no perfil.'
    : notice;
}
