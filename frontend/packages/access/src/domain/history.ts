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

/** O que troca ids por nomes no histórico: a unidade, as pessoas citadas (o servidor manda) e o diretório. */
export type HistoryNames = {
  plant: string;
  people: Record<string, string>;
  teams: { id: string; name: string }[];
  profiles: { id: string; name: string }[];
  sectors: { id: string; name: string }[];
  modules: AccessModule[];
};

/** Palavras que o servidor grava no alvo e nas trocas do motivo, como a tela as mostra. */
const words: Record<string, string> = {
  "*": "toda a unidade",
  "-": "sem perfil",
  allow: "permitido",
  deny: "negado",
  inherit: "herdado",
  true: "sim",
  false: "não",
};
const sectorFields: Record<string, string> = {
  productionStep: "Etapa da produção",
  cutting: "Corte a laser",
  parameters: "Parâmetros",
};
const parameterKinds: Record<string, string> = {
  time: "Tempo",
  material: "Material",
  info: "Informativo",
  number: "Número",
};
/** O ponto decimal entre dois dígitos: `2.00` vira `2,00`. */
const DECIMAL_POINT = /(?<=\d)\.(?=\d)/g;
const ID = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/g;
const ARROW = / (?:→|->) /;

const comma = (text: string) => text.replace(DECIMAL_POINT, ",");

function named(token: string, names: HistoryNames): string {
  const record = [...names.teams, ...names.profiles, ...names.sectors].find((r) => r.id === token);
  return names.people[token] ?? record?.name ?? catalogLabel(token, names.modules) ?? words[token] ?? token;
}

const ONLY_ID = new RegExp("^" + ID.source + "$");

/**
 * O alvo sem a unidade e com nomes no lugar dos ids: `Maria · Estoque · Consultar · toda a unidade`. O id que o Acesso não
 * sabe nomear (material, produto, OS) sai do alvo: o motivo da operação traz o nome; sem nada a mostrar, fica "—".
 */
export function historyTarget(target: string, names: HistoryNames): string {
  const parts = target.split("/");
  const shown = (parts[0] === names.plant ? parts.slice(1) : parts)
    .map((part) => named(part, names))
    .filter((part) => !ONLY_ID.test(part));
  return shown.join(" · ") || "—";
}

/**
 * O motivo como a tela mostra: a troca (`allow → deny`, `- → {perfil}`) em palavras e nomes, a alteração do setor em
 * campos, os ids citados pelo nome e os números com vírgula; o texto livre fica como veio.
 */
export function historyReason(reason: string, names: HistoryNames): string {
  if (reason.startsWith("productionStep=")) return sectorChange(reason);
  const [before, after, ...rest] = reason.split(ARROW);
  if (after !== undefined && !rest.length && !(before + after).includes(" "))
    return named(comma(before), names) + " → " + named(comma(after), names);
  return comma(reason)
    .replaceAll("->", "→")
    .replace(ID, (id) => named(id, names));
}

/** `productionStep=true;cutting=false;parameters=Tempo:time`, como o setor alterado grava. */
function sectorChange(reason: string): string {
  return reason
    .split(";")
    .map((field) => {
      const [key, value = ""] = field.split("=");
      return (
        (sectorFields[key] ?? key) + ": " + (key === "parameters" ? parameterList(value) : (words[value] ?? value))
      );
    })
    .join(" · ");
}

function parameterList(list: string): string {
  if (!list) return "nenhum";
  return list
    .split(",")
    .map((parameter) => {
      const cut = parameter.lastIndexOf(":");
      const kind = parameter.slice(cut + 1);
      return `${parameter.slice(0, cut)} (${parameterKinds[kind] ?? kind})`;
    })
    .join(", ");
}
