import { actionLabel } from "./actionLabels";
import type { AccessModule } from "./administration";

/**
 * Rótulos do histórico de acessos (`access_audit.action`); o que não estiver aqui usa o nome da permissão no catálogo
 * ("Kanban · Consultar") e, por último, o rótulo da ação operacional antiga.
 */
const historyLabels: Record<string, string> = {
  "account.create": "Cadastrou usuário",
  "account.update": "Alterou usuário",
  "account.remove": "Removeu usuário",
  "account.password.reset": "Redefiniu senha",
  "admin.grant": "Tornou administrador",
  "admin.revoke": "Retirou administrador",
  "profile.create": "Criou perfil",
  "profile.update": "Alterou perfil",
  "profile.remove": "Removeu perfil",
  "team.create": "Criou equipe",
  "team.update": "Alterou equipe",
  "team.remove": "Removeu equipe",
  "sector.create": "Criou setor",
  "sector.remove": "Removeu setor",
  "sector.update": "Alterou setor",
  "access.rule": "Alterou regra de acesso",
  "access.profile": "Trocou o perfil",
  "access.grant": "Concedeu permissão",
  "access.revoke": "Revogou permissão",
  "context.read": "Tentou entrar no ERP",
  "planning.separation.cancel": "Cancelou separação",
  "stock.reverse": "Estornou movimento de estoque",
  "stock.opening-cost.change": "Alterou custo do inventário inicial",
  "purchasing.reverse": "Estornou compra",
  "purchasing.price.change": "Alterou preço da matéria-prima",
  "sales.cancel": "Cancelou venda",
  "costs.channel.change": "Alterou canal de venda",
  "costs.listing.change": "Alterou preço de referência",
  "costs.stage-rate.change": "Alterou R$/hora das etapas",
  "costs.base-price.change": "Alterou preço base de venda",
  "engineering.catalog.remove": "Excluiu cadastro",
  "stock.opening.correct": "Corrigiu saldo inicial",
  "costs.estimate.correct": "Corrigiu estimativa de custo",
};

export function historyLabel(action: string, modules: AccessModule[]): string {
  return historyLabels[action] ?? catalogLabel(action, modules) ?? actionLabel(action);
}

function catalogLabel(key: string, modules: AccessModule[]): string | undefined {
  for (const module of modules) {
    const permission = [...module.actions, ...module.fields].find((p) => p.key === key);
    if (permission) return `${module.name} · ${permission.label}`;
  }
  return undefined;
}

/** Negativas iguais no mesmo minuto chegam somadas: "Negado (12 vezes)". */
export function historyResult(result: string, occurrences: number): string {
  if (result !== "denied") return "Permitido";
  return occurrences > 1 ? `Negado (${occurrences} vezes)` : "Negado";
}
