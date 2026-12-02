import { createContext, useContext } from "react";
import type { ApiClient } from "../api/http";
import { DEFAULT_TIME_ZONE } from "../format/dates";
import type { Navigate } from "../navigation/routes";

/** Ações operacionais conferidas pelo backend em cada pedido. A interface só esconde o que não será aceito. */
export type Action =
  | "access.operations"
  | "costs.read"
  | "dashboard.management"
  | "dashboard.read"
  | "engineering.edit"
  | "engineering.publish"
  | "engineering.read"
  | "outsourcing.read"
  | "outsourcing.write"
  | "planning.read"
  | "planning.write"
  | "production.close"
  | "production.correct"
  | "production.create"
  | "production.read"
  | "production.receive"
  | "production.release"
  | "production.report"
  | "purchases.read"
  | "purchases.write"
  | "sales.read"
  | "sales.write"
  | "stock.read"
  | "stock.write"
  | "team.read";

export type Sector = { id: string; name: string };
export type Plant = Sector & { groupName: string; timeZone?: string; actions: string[]; sectors: Sector[] };

export type PlantSession = {
  plant: Plant;
  accountId: string;
  /** Cliente já prefixado com a unidade. */
  api: ApiClient;
  navigate: Navigate;
};

export const PlantSessionContext = createContext<PlantSession | null>(null);

export function usePlantSession(): PlantSession {
  const session = useContext(PlantSessionContext);
  if (!session) throw new Error("Tela fora de uma unidade");
  return session;
}

export function useApi(): ApiClient {
  return usePlantSession().api;
}

export function useNavigate(): Navigate {
  return usePlantSession().navigate;
}

export function usePermission(action: Action): boolean {
  return usePlantSession().plant.actions.includes(action);
}

/** Fuso da fábrica para datas e para o calendário do turno. */
export function useTimeZone(): string {
  return usePlantSession().plant.timeZone ?? DEFAULT_TIME_ZONE;
}

/** Chave de armazenamento de um comando, isolada por pessoa e unidade. */
export function useCommandKey(...parts: string[]): string {
  const { accountId, plant } = usePlantSession();
  return "erp.command." + JSON.stringify([accountId, plant.id, ...parts]);
}
