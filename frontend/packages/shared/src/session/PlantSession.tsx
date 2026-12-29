import { createContext, useContext } from "react";
import type { ApiClient } from "../api/http";
import type { components } from "../api/schema";
import { COMMAND_PREFIX } from "../commands/useIdempotentCommand";
import { DEFAULT_TIME_ZONE } from "../format/dates";
import type { Navigate, Route } from "../navigation/routes";

/**
 * Ação anunciada pela unidade, conferida pelo backend em cada pedido; a interface só esconde o que não será aceito.
 * O tipo vem do `docs/openapi.json`, que o `PermissionKeysTest` confere contra o catálogo do backend.
 */
export type Action = components["schemas"]["WorkAction"];

export type Sector = { id: string; name: string };
/**
 * `managed`: a unidade usa a administração de usuários e as ações vêm do perfil por setor (`stock.unit`,
 * `board.open`...). Sem ela valem as concessões operacionais (`stock.read`...). `accessRevision` muda a cada
 * alteração de permissão e descarta dados, detalhes abertos e rascunhos da tela.
 */
export type Plant = Sector & {
  groupName: string;
  timeZone?: string;
  actions: Action[];
  sectors: Sector[];
  managed?: boolean;
  accessRevision?: string;
  /** Endereço do Financeiro do cliente, só para quem pode abri-lo. */
  financeUrl?: string | null;
};

export type PlantSession = {
  plant: Plant;
  accountId: string;
  /** Cliente já prefixado com a unidade. */
  api: ApiClient;
  navigate: Navigate;
  /** A tela de antes desta: a lista a que se volta devolve o foco ao item que foi aberto. */
  previous?: Route;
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

/** A tela anterior, para a lista devolver o foco ao item aberto. */
export function usePreviousRoute(): Route | undefined {
  return usePlantSession().previous;
}

export function usePermission(action: Action): boolean {
  return usePlantSession().plant.actions.includes(action);
}

/** Ação exigida conforme o modelo da unidade: a do perfil (`managed`) ou a concessão operacional. */
export function allows(plant: Plant, managed: Action, legacy: Action): boolean {
  return plant.actions.includes(plant.managed ? managed : legacy);
}

export function useAllowed(managed: Action, legacy: Action): boolean {
  return allows(usePlantSession().plant, managed, legacy);
}

/** Fuso da fábrica para datas e para o calendário do turno. */
export function useTimeZone(): string {
  return usePlantSession().plant.timeZone ?? DEFAULT_TIME_ZONE;
}

/** Chave de armazenamento de um comando, isolada por pessoa e unidade. */
export function useCommandKey(...parts: string[]): string {
  const { accountId, plant } = usePlantSession();
  return COMMAND_PREFIX + JSON.stringify([accountId, plant.id, ...parts]);
}
