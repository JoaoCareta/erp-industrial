import type { Plant } from "../../shared/session/PlantSession";
import { eventGroups } from "./indicators";

type Access = Pick<Plant, "actions" | "managed">;

/**
 * Leituras do painel. Sem administração de usuários valem as concessões operacionais. Numa unidade
 * `managed`, o painel inteiro exige `dashboard.unit`; sem ele restam só os blocos do Kanban (`board.open`).
 * Valores de Gestão exigem também o dado financeiro do perfil (`dashboard.data.prices` ou `.costs`).
 */
export function dashboardAccess({ actions, managed }: Access) {
  const can = (action: string) => actions.includes(action);
  const whole = !managed || can("dashboard.unit");
  const unit = (key: string) => whole && can(key + ".unit");
  const sources = managed
    ? [
        ...(can("board.open") ? ["production.read"] : []),
        ...["planning", "stock", "outsourcing"].filter(unit).map((key) => key + ".read"),
      ]
    : actions;
  const metrics = (["sales", "outsourcing"] as const).filter(
    (key) =>
      can("dashboard.management") &&
      can(key + ".read") &&
      (!managed || (unit(key) && can("dashboard.data." + (key === "sales" ? "prices" : "costs")))),
  );
  function showKind(kind: string): boolean {
    if (!managed) return can(eventGroups.find((group) => group.kind === kind)?.action ?? "");
    if (kind === "stage") return can("board.open");
    if (kind === "purchase") return unit("purchases") && can("dashboard.data.prices");
    return unit(kind === "sale" ? "sales" : "orders");
  }
  return { whole, metrics, showKind, canRead: (action: string) => sources.includes(action) };
}
