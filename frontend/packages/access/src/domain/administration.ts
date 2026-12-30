import { ApiError, refusalDetail, Status, unansweredText } from "@erp/shared/api/http";
import type { components } from "@erp/shared/api/schema";
import type { Schedule } from "./schedule";

export type Capability =
  | "people.write"
  | "people.delete"
  | "people.preview"
  | "people.delegate"
  | "teams.write"
  | "teams.delete"
  | "profiles.write"
  | "profiles.delete"
  | "sectors.write";
export type Named = { id: string; name: string };
export type Rule = { key: string; sectorId: string | null; decision: "allow" | "deny" };
/**
 * `bySector`: a permissão vale num setor; as demais só em todos os setores da unidade. `requires`: as caixas do mesmo
 * módulo que ela exige para valer, que a tela marca junto.
 */
export type Permission = { key: string; label: string; bySector: boolean; requires: string[] };
/** `bySector`: o módulo abre por setor (Ordens, Kanban, Equipe, Painel, Produtividade); os demais só na unidade inteira. */
export type AccessModule = Named & { bySector: boolean; actions: Permission[]; fields: Permission[] };
export type Person = Named & {
  login: string;
  /** Recebe o link de "Esqueceu sua senha?"; vazio quando não cadastrado. */
  email?: string;
  administrator: boolean;
  revision: number;
  teamIds: string[];
  rules: Rule[];
  profileId?: string | null;
  effective?: { moduleId: string; access: string; scope: string }[];
};
/** Linha da lista paginada de pessoas; a ficha completa vem de `people/{id}`. */
export type PersonEntry = Named & Pick<Person, "login" | "administrator" | "teamIds" | "profileId">;
/** `memberNames`: os nomes dos integrantes, que o cartão da equipe lista. */
export type Team = Named & {
  sectorId: string;
  rights: string[];
  revision: number;
  memberIds: string[];
  memberNames: string[];
  /** O horário em vigor; nulo quando a equipe nunca teve um. */
  schedule: Schedule | null;
};
/** `unit`: vale na unidade inteira; `sectors`: só nos setores das equipes da pessoa. */
export type ProfileScope = "unit" | "sectors";
export type Profile = Named & {
  description: string;
  scope: ProfileScope;
  rights: string[];
  revision: number;
  /** Quantas pessoas usam o perfil. */
  members: number;
};
/**
 * Setor da unidade: `productionStep` falso é setor administrativo, fora das etapas do roteiro da Engenharia; `parameters` são
 * os campos que o cartão da etapa do setor mostra na ficha.
 */
export type DirectorySector = components["schemas"]["DirectorySector"] & {
  /** O que impede a exclusão; ausente na resposta de um servidor anterior a este campo. */
  usage?: components["schemas"]["SectorUsage"];
};
export type Directory = {
  capabilities: Capability[];
  teams: Team[];
  profiles: Profile[];
  sectors: DirectorySector[];
  modules: AccessModule[];
};
export type PersonInput = Pick<Person, "name" | "login" | "administrator" | "teamIds" | "rules"> & {
  email: string;
  temporaryPassword?: string;
  profileId: string | null;
};
export type ProfileInput = Pick<Profile, "name" | "description" | "scope" | "rights">;
/** Sem `schedule`, o horário da equipe fica como está. */
export type TeamInput = Pick<Team, "name" | "sectorId" | "rights"> & { memberIds: string[]; schedule?: Schedule };
export type Preview = {
  available: boolean;
  /** `product`: raia do roteiro do produto, separada da raia de peça com o mesmo nome. */
  lanes: {
    name: string;
    product?: boolean;
    cards: { order: string; label: string; fields: { label: string; value: string }[] }[];
  }[];
};
export type DirectoryKind = "people" | "teams" | "profiles" | "sectors";
export type Screen =
  | "people"
  | "newPerson"
  | "editPerson"
  | "preview"
  | "teams"
  | "newTeam"
  | "editTeam"
  | "profiles"
  | "newProfile"
  | "editProfile"
  | "history";

export const scopeLabels: Record<ProfileScope, string> = {
  sectors: "Só nos setores das equipes da pessoa",
  unit: "Unidade inteira",
};

export function profileName(directory: Directory, person: Pick<Person, "profileId">): string | undefined {
  return directory.profiles.find((p) => p.id === person.profileId)?.name;
}

export function teamNames(directory: Directory, person: Pick<Person, "teamIds">): string {
  return directory.teams
    .filter((t) => person.teamIds.includes(t.id))
    .map((t) => t.name)
    .join(", ");
}

/** Marca ou desmarca o id: a caixa de seleção sempre inverte o estado que mostra. */
export function toggledIds(current: string[], id: string) {
  return current.includes(id) ? current.filter((item) => item !== id) : [...current, id];
}

/**
 * A caixa [key] do [module] marcada ou desmarcada no perfil ou na equipe: marcar traz junto o que ela exige (`requires`:
 * o Consultar do módulo e, nas ações que gravam registros completos na unidade inteira, os campos dele), e desmarcar tira
 * as caixas que a exigem (dia na fábrica, R1-02; terceiro dia, T1-06).
 */
export function toggledRight(module: AccessModule, rights: string[], key: string) {
  const options = [...module.actions, ...module.fields];
  if (rights.includes(key))
    return rights.filter((right) => right !== key && !options.some((o) => o.key === right && o.requires.includes(key)));
  const required = options.find((option) => option.key === key)?.requires ?? [];
  return [...rights, key, ...required.filter((right) => !rights.includes(right))];
}

/** Módulos que se marcam em Permissões por módulo: num setor, só os que abrem por setor (revalidação R2AN03). */
export function scopedModules(directory: Directory, sectorId: string | null): AccessModule[] {
  return grantableModules(directory, sectorId !== null);
}

/**
 * Módulos e opções que se concedem; [inSector] (regra num setor, perfil por setor ou equipe) deixa só o que vale num setor
 * (revalidação R3AN01; dia na fábrica, A1-09).
 */
export function grantableModules(directory: Directory, inSector: boolean): AccessModule[] {
  const modules = directory.modules.filter((m) => m.id !== "admin" && (!inSector || m.bySector));
  if (!inSector) return modules;
  const local = (options: Permission[]) => options.filter((option) => option.bySector);
  return modules.map((m) => ({ ...m, actions: local(m.actions), fields: local(m.fields) }));
}

/** Só as chaves de [rights] que [modules] oferecem: a que a tela não mostra não vai ao servidor. */
export function offeredRights(modules: AccessModule[], rights: string[]) {
  const offered = new Set(modules.flatMap((m) => [...m.actions, ...m.fields]).map((option) => option.key));
  return rights.filter((key) => offered.has(key));
}

/** Replaces the rule for one permission within one sector scope; an empty decision inherits. */
export function applyRule(rules: Rule[], key: string, sectorId: string | null, value: string): Rule[] {
  const remaining = rules.filter((rule) => rule.key !== key || rule.sectorId !== sectorId);
  if (value === "allow" || value === "deny") remaining.push({ key, sectorId, decision: value });
  return remaining;
}

/**
 * O que vale no escopo sem a regra dele, como o servidor decide (revalidação RAN01). Na unidade inteira, só o perfil da
 * unidade: a equipe e o perfil setorial valem nos setores, nunca na unidade inteira. Num setor, a regra pessoal da unidade
 * vem antes; sem ela, o perfil da unidade, o perfil setorial nos setores das equipes da pessoa e a equipe do setor.
 */
export function inherited(
  directory: Directory,
  access: { teamIds: string[]; profileId?: string | null; rules?: Rule[] },
  key: string,
  sectorId: string | null,
): boolean {
  const profile = directory.profiles.find((p) => p.id === access.profileId);
  const unitWide = !!profile?.rights.includes(key) && profile.scope === "unit";
  if (sectorId === null) return unitWide;
  const unitRule = access.rules?.find((r) => r.key === key && r.sectorId === null);
  if (unitRule) return unitRule.decision === "allow";
  const teams = directory.teams.filter((t) => access.teamIds.includes(t.id) && t.sectorId === sectorId);
  return unitWide || (teams.length > 0 && !!profile?.rights.includes(key)) || teams.some((t) => t.rights.includes(key));
}

/** Marcado quando a exceção da pessoa permite ou, sem exceção, quando a equipe concede. */
export function isAllowed(rules: Rule[], key: string, sectorId: string | null, base: boolean): boolean {
  const rule = rules.find((r) => r.key === key && r.sectorId === sectorId);
  return rule ? rule.decision === "allow" : base;
}

/** Grava só a diferença para a equipe: voltar ao que a equipe concede remove a exceção. */
export function setAllowed(
  rules: Rule[],
  scope: { key: string; sectorId: string | null },
  value: boolean,
  base: boolean,
) {
  return applyRule(rules, scope.key, scope.sectorId, value === base ? "" : decisionOf(value));
}

/**
 * A caixa [key] da ficha da pessoa marcada ou desmarcada no alcance [sectorId]: como no perfil ([toggledRight]), marcar
 * traz o que ela exige e desmarcar tira o que a exige, no mesmo alcance; só muda a regra das caixas que mudaram, sobre o
 * que o perfil e as equipes dão ([base]) (terceiro dia, T1-01).
 */
export function toggledRules(
  module: AccessModule,
  rules: Rule[],
  scope: { key: string; sectorId: string | null },
  base: (key: string) => boolean,
) {
  const { key, sectorId } = scope;
  const keys = [...module.actions, ...module.fields].map((option) => option.key);
  const before = keys.filter((k) => isAllowed(rules, k, sectorId, base(k)));
  const after = toggledRight(module, before, key);
  return keys
    .filter((k) => before.includes(k) !== after.includes(k))
    .reduce((next, k) => setAllowed(next, { key: k, sectorId }, after.includes(k), base(k)), rules);
}

function decisionOf(allowed: boolean) {
  return allowed ? "allow" : "deny";
}

/** Outra gravação segurava os mesmos dados (ADR 0010): nada foi gravado, e a frase do servidor pede para tentar de novo. */
export function heldByAnother(error: unknown): error is ApiError {
  return (
    error instanceof ApiError &&
    error.status === Status.UNAVAILABLE &&
    /gravando os mesmos dados/.test(error.serverMessage ?? "")
  );
}

/**
 * Mensagem de um comando recusado: o motivo do domínio quando o servidor o manda (perfil ou equipe com o mesmo nome, login
 * ou e-mail em uso, e-mail ou senha recusados, setor já excluído por outra sessão); o texto da tela só quando ele não vem.
 */
export function administrationError(error: unknown, kind: DirectoryKind, mode?: "delete") {
  if (heldByAnother(error)) return error.message;
  const status = error instanceof ApiError ? error.status : undefined;
  if (status === Status.UNAVAILABLE && kind === "people")
    return unansweredText(
      error,
      "O servidor não confirmou a operação. Confira o cadastro antes de tentar novamente. Se o problema persistir, peça à administração para verificar o serviço de identidades.",
    );
  if (status === Status.UNAUTHORIZED || status === Status.FORBIDDEN) return "Acesso negado.";
  const refusal = refusalText(status, kind, mode);
  if (refusal === undefined)
    return unansweredText(error, "O servidor não confirmou a operação. Confira os dados antes de reenviar.");
  return refusalDetail(error as ApiError, refusal);
}

function refusalText(status: number | undefined, kind: DirectoryKind, mode?: "delete") {
  // A tela só oferece excluir o setor sem equipe; o servidor ainda barra o que regra pessoal ou função usa.
  if (status === Status.CONFLICT && kind === "sectors" && mode === "delete")
    return "Setor em uso: ainda há regra pessoal ou função ligada a ele.";
  if (status === Status.CONFLICT)
    return "Os dados mudaram ou já existe um cadastro com essas informações. Confira a ficha atual antes de salvar novamente.";
  if (status === Status.BAD_REQUEST) return "Confira os dados informados e tente novamente.";
  if (status === Status.NOT_FOUND) return "O cadastro não existe mais. Recarregue os cadastros para ver a lista atual.";
  return undefined;
}
