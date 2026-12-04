import { actionLabel } from "./actionLabels";

/** Rótulos do histórico de acessos (`access_audit.action`); o que não estiver aqui usa o rótulo da permissão. */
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
  "access.rule": "Alterou regra de acesso",
  "access.profile": "Trocou o perfil",
  "access.grant": "Concedeu permissão",
  "access.revoke": "Revogou permissão",
  "context.read": "Entrou no ERP",
  "planning.separation.cancel": "Cancelou separação",
  "stock.reverse": "Estornou movimento de estoque",
  "stock.opening-cost.change": "Alterou custo do inventário inicial",
  "purchasing.reverse": "Estornou compra",
  "sales.cancel": "Cancelou venda",
  "costs.channel.change": "Alterou canal de venda",
  "costs.listing.change": "Alterou preço de referência",
  "costs.stage-rate.change": "Alterou R$/hora das etapas",
  "costs.base-price.change": "Alterou preço base de venda",
  "engineering.catalog.remove": "Excluiu cadastro",
  "stock.opening.correct": "Corrigiu saldo inicial",
  "costs.estimate.correct": "Corrigiu estimativa de custo",
};

export function historyLabel(action: string): string {
  return historyLabels[action] ?? actionLabel(action);
}

/** Negativas iguais no mesmo minuto chegam somadas: "Negado (12 vezes)". */
export function historyResult(result: string, occurrences: number): string {
  if (result !== "denied") return "Permitido";
  return occurrences > 1 ? `Negado (${occurrences} vezes)` : "Negado";
}
