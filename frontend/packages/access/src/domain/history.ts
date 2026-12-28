import { formatDate } from "@erp/shared/format/dates";
import { money } from "@erp/shared/format/money";
import { orderNumber } from "@erp/shared/format/order";
import { actionLabel, actionLabels } from "./actionLabels";
import type { AccessModule } from "./administration";
import { FIELDS, historyFields } from "./historyFields";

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
  "production.release": "Liberou OS",
  "production.close": "Encerrou OS",
  "production.report.reverse": "Estornou apontamento",
  "production.report.worked": "Corrigiu tempo do apontamento",
  // Terceiro dia, T1-18: a recontagem da conferência de kits, a divergência que a refeita substituiu e a conciliação.
  "production.recount": "Corrigiu conferência",
  "production.recount.replace": "Substituiu recontagem",
  "production.recount.resolve": "Conciliou divergência",
  // A1: a perda da unidade que terminou o roteiro do produto sem conferência, apontada na conferência.
  "production.finished.loss": "Apontou perda depois do roteiro",
  "planning.separation.cancel": "Cancelou separação",
  "stock.reverse": "Estornou movimento de estoque",
  "stock.opening-cost.change": "Alterou custo do inventário inicial",
  "purchasing.reverse": "Estornou compra",
  "purchasing.price.change": "Alterou preço da matéria-prima",
  "sales.cancel": "Cancelou venda",
  "costs.channel.change": "Alterou canal de venda",
  "costs.listing.change": "Alterou preço ou taxa do produto no canal",
  "costs.stage-rate.change": "Alterou R$/hora das etapas",
  "costs.base-price.change": "Alterou preço base de venda",
  "engineering.catalog.remove": "Excluiu cadastro",
  "engineering.sheet.remove": "Excluiu versão da ficha",
  "productivity.maintenance.reverse": "Estornou manutenção",
  "stock.opening.correct": "Corrigiu saldo inicial",
  "costs.estimate.correct": "Corrigiu estimativa de custo",
};

export function historyLabel(action: string, modules: AccessModule[], result?: string): string {
  // O que aconteceu sai no pretérito; a tentativa negada de uma ação antiga diz o que a pessoa tentou ("Liberar OS").
  if (result === "denied" && action in actionLabels) return actionLabel(action);
  return historyLabels[action] ?? catalogLabel(action, modules) ?? actionLabel(action);
}

function catalogLabel(key: string, modules: AccessModule[]): string | undefined {
  for (const module of modules) {
    const permission = [...module.actions, ...module.fields].find((p) => p.key === key);
    if (permission) return `${module.name} · ${permission.label}`;
  }
  // O guard da unidade grava a chave do módulo quando a pessoa não o tem aberto inteiro (Terceiro dia, Q1-10).
  const module = modules.find((m) => m.id === key);
  return module && `Tentou acessar o módulo ${module.name} inteiro`;
}

/** Negativas iguais no mesmo minuto chegam somadas: "Negado (12 vezes)". */
export function historyResult(result: string, occurrences: number): string {
  if (result !== "denied") return "Permitido";
  return occurrences > 1 ? `Negado (${occurrences} vezes)` : "Negado";
}

/**
 * O que troca ids por nomes no histórico: a unidade, o diretório e o que o servidor nomeia ([cited]): as pessoas citadas e os
 * perfis, equipes e setores que já não estão no diretório.
 */
export type HistoryNames = {
  plant: string;
  cited: Record<string, string>;
  teams: { id: string; name: string }[];
  profiles: { id: string; name: string }[];
  sectors: { id: string; name: string }[];
  modules: AccessModule[];
};

/** Palavras que o servidor grava no alvo e nas trocas do motivo, como a tela as mostra. */
const words: Record<string, string> = {
  "*": "toda a unidade",
  // Dia na fábrica, R1-03: a regra do perfil por setor.
  "@teams": "só nos setores das equipes da pessoa",
  "-": "sem perfil",
  allow: "permitido",
  deny: "negado",
  inherit: "herdado",
  true: "sim",
  false: "não",
};
/** O cadastro excluído (`catalog/material/{id}`) pelo tipo; o código e o nome vêm no motivo. */
const catalogKinds: Record<string, string> = {
  category: "Família do material",
  unit: "Unidade",
  material: "Material",
  product: "Produto",
  part: "Peça",
};
/** O ponto decimal entre dois dígitos: `2.00` vira `2,00`. */
const DECIMAL_POINT = /(?<=\d)\.(?=\d)/g;
/** A fração com três casas ou mais, como a quantidade do estoque (seis casas): perde os zeros à direita. */
const LONG_FRACTION = /(?<=\d)\.\d{3,}/g;
const CIVIL_DATE = /\b\d{4}-\d{2}-\d{2}\b/g;
const ORDER = /\bOS (\d+)\b/g;
const ID = /[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}/g;
const ONLY_ID = new RegExp("^" + ID.source + "$");
const ARROW = / (?:→|->) /;

function fraction(digits: string): string {
  let end = digits.length;
  while (end > 1 && digits[end - 1] === "0") end--;
  return end > 1 ? "," + digits.slice(1, end) : "";
}

/** O registro antigo grava "{n} kits"; a tela de hoje diz "unidades" (PR 1 do kit). */
const OLD_UNITS = /(\d) kits\b/g;
/** Uma unidade no singular: a venda e a separação canceladas gravam "{n} unidades" (revalidação R2AN02). */
const ONE_UNIT = /(?<!\d)1 unidades\b/g;

/** O texto gravado como a tela mostra: `5.000000` vira `5`, `2026-12-11` vira `11/12/2026`, `OS 8` vira `OS-0008`. */
function shown(text: string): string {
  return text
    .replace(LONG_FRACTION, fraction)
    .replace(DECIMAL_POINT, ",")
    .replace(CIVIL_DATE, formatDate)
    .replace(ORDER, (_, number: string) => orderNumber(Number(number)))
    .replaceAll(" -> ", " → ")
    .replaceAll("->", " → ")
    .replace(OLD_UNITS, "$1 unidades")
    .replace(ONE_UNIT, "1 unidade");
}

/** `48.2->0` vira `R$ 48,20 → R$ 0,00`. */
const moneyChange = (change: string) =>
  change
    .split("->")
    .map((value) => money(value))
    .join(" → ");

function named(token: string, names: HistoryNames): string {
  const record = [...names.teams, ...names.profiles, ...names.sectors].find((r) => r.id === token);
  return record?.name ?? names.cited[token] ?? catalogLabel(token, names.modules) ?? words[token] ?? token;
}

/** Um trecho inteiro com nome ou palavra própria (id, `allow`, `-`) troca por ela; o resto sai formatado. */
function phrase(text: string, names: HistoryNames): string {
  const whole = named(text, names);
  return whole === text ? shown(text).replace(ID, (id) => named(id, names)) : whole;
}

/** Ações cujo alvo termina na troca de valores em reais (`48.2->0`): a tela mostra `R$ 48,20 → R$ 0,00` (A1-46). */
const moneyTargets = new Set(["costs.estimate.correct"]);
const MONEY_CHANGE = /^-?\d+(\.\d+)?->-?\d+(\.\d+)?$/;

/**
 * O alvo sem a unidade e com nomes no lugar dos ids: `Maria · Estoque · Consultar · toda a unidade`. O id que o Acesso não
 * sabe nomear (material, produto, OS) sai do alvo: o motivo da operação traz o nome; sem nada a mostrar, fica "—". Na
 * [action] com valores em reais, a troca sai em reais.
 */
export function historyTarget(target: string, names: HistoryNames, action = ""): string {
  // O servidor codifica o "/" e o "%" do nome num trecho do alvo (`auditSegment`): o nome sai inteiro (revalidação R2AN01).
  const parts = target.split("/").map((part) => part.replace(/%(25|2F)/g, (code) => (code === "%25" ? "%" : "/")));
  const own = parts[0] === names.plant ? parts.slice(1) : parts;
  const [area, kind = ""] = own;
  if (area === "catalog") return catalogKinds[kind] ?? kind;
  const money = moneyTargets.has(action);
  const shownParts = own
    .map((part) => (money && MONEY_CHANGE.test(part) ? moneyChange(part) : phrase(part, names)))
    .filter((part) => !ONLY_ID.test(part));
  return shownParts.join(" · ") || "—";
}

/**
 * Ações cujo motivo termina num valor em reais: a troca de preço (`Lixa: 1.20 -> 1.00`, dia na fábrica, R1-10) e o valor da
 * compra estornada (`1000 PL de Madeireira, compra de 2026-12-12: 40200.00`, Terceiro dia, T1-15).
 */
const moneyReasons = new Set(["purchasing.price.change", "purchasing.reverse"]);
const MONEY = /^-?\d+(\.\d+)?$/;
/** O que separa o nome do material da troca de preço. */
const NAMED = ": ";

/** O começo como o resto da tela mostra (a data, a quantidade) e o valor depois do último ": " em reais. */
function priceChange(reason: string): string {
  const named = reason.lastIndexOf(NAMED);
  // O estorno gravado antes do T1-15 não tem o valor da compra.
  if (named < 0) return shown(reason);
  const cut = named + NAMED.length;
  const sides = reason
    .slice(cut)
    .split("->")
    .map((side) => side.trim());
  return shown(reason.slice(0, cut)) + sides.map((side) => (MONEY.test(side) ? money(side) : side)).join(" → ");
}

/**
 * O motivo como a tela mostra: a troca (`allow → deny`, `- → {perfil}`) em palavras e nomes, a alteração do setor, do canal e
 * do preço em campos ([historyFields]), os ids citados pelo nome, os números com vírgula, a data em dd/mm/aaaa e a OS pelo número.
 * Na [action] com troca de preço, a troca sai em reais.
 */
export function historyReason(reason: string, names: HistoryNames, action = ""): string {
  if (moneyReasons.has(action)) return priceChange(reason);
  if (FIELDS.test(reason)) return historyFields(reason, (token) => named(token, names));
  return reason
    .split(ARROW)
    .map((side) => phrase(side, names))
    .join(" → ");
}
