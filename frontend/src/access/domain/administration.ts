export type Capability =
  "people.write" | "people.delete" | "people.preview" | "people.delegate" | "teams.write" | "teams.delete";
export type Named = { id: string; name: string };
export type Rule = { key: string; sectorId: string | null; decision: "allow" | "deny" };
export type Permission = { key: string; label: string };
export type AccessModule = Named & { actions: Permission[]; fields: Permission[] };
export type Person = Named & {
  login: string;
  administrator: boolean;
  revision: number;
  teamIds: string[];
  rules: Rule[];
  effective?: { moduleId: string; access: string; scope: string }[];
};
export type Team = Named & { sectorId: string; rights: string[]; revision: number };
export type Directory = {
  capabilities: Capability[];
  people: Person[];
  teams: Team[];
  sectors: Named[];
  modules: AccessModule[];
};
export type PersonInput = Pick<Person, "name" | "login" | "administrator" | "teamIds" | "rules"> & {
  temporaryPassword?: string;
};
export type TeamInput = Pick<Team, "name" | "sectorId" | "rights"> & { memberIds: string[] };
export type Preview = {
  available: boolean;
  lanes: { name: string; cards: { order: string; label: string; fields: { label: string; value: string }[] }[] }[];
};
export type DirectoryKind = "people" | "teams";
export type Screen =
  "people" | "newPerson" | "editPerson" | "deletePerson" | "preview" | "teams" | "newTeam" | "editTeam" | "deleteTeam";

/** Memberships come from the directory snapshot confirmed by the server. */
export function teamMembers(directory: Directory, teamId: string): Person[] {
  return directory.people.filter((person) => person.teamIds.includes(teamId));
}

export function teamNames(directory: Directory, person: Person): string {
  return directory.teams
    .filter((t) => person.teamIds.includes(t.id))
    .map((t) => t.name)
    .join(", ");
}

export function selectedIds(current: string[], id: string, checked: boolean) {
  return checked ? [...current, id] : current.filter((item) => item !== id);
}

/** Replaces the rule for one permission within one sector scope; an empty decision inherits. */
export function applyRule(rules: Rule[], key: string, sectorId: string | null, value: string): Rule[] {
  const remaining = rules.filter((rule) => rule.key !== key || rule.sectorId !== sectorId);
  if (value === "allow" || value === "deny") remaining.push({ key, sectorId, decision: value });
  return remaining;
}

/** Acesso vindo das equipes (perfis) marcadas: no escopo de todos os setores, basta uma equipe conceder. */
export function inherited(directory: Directory, teamIds: string[], key: string, sectorId: string | null): boolean {
  return directory.teams.some(
    (t) => teamIds.includes(t.id) && (sectorId === null || t.sectorId === sectorId) && t.rights.includes(key),
  );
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
  return applyRule(rules, scope.key, scope.sectorId, value === base ? "" : value ? "allow" : "deny");
}

export function administrationError(status: number | undefined, kind: DirectoryKind) {
  if (status === 503 && kind === "people")
    return "O servidor não confirmou a operação. Confira o cadastro antes de tentar novamente. Se o problema persistir, peça à administração para verificar o serviço de identidades.";
  if (status === 409)
    return "Os dados mudaram ou já existe um cadastro com essas informações. Confira a ficha atual antes de salvar novamente.";
  if (status === 400) return "Confira os dados informados e tente novamente.";
  if (status === 401 || status === 403) return "Acesso negado.";
  return "O servidor não confirmou a operação. Confira os dados antes de reenviar.";
}
