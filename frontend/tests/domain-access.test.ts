import { describe, expect, test } from "vitest";
import { actionLabel } from "../packages/access/src/domain/actionLabels";
import {
  administrationError,
  applyRule,
  inherited,
  isAllowed,
  profileName,
  scopeLabels,
  scopedModules,
  setAllowed,
  teamNames,
  toggledIds,
  toggledRight,
  toggledRules,
  type AccessModule,
  type Directory,
  type Person,
  type Profile,
  type Rule,
  type Team,
} from "../packages/access/src/domain/administration";
import { initials } from "../packages/access/src/domain/initials";
import { ApiError } from "../packages/shared/src/api/http";

const person = (id: string, patch: Partial<Person> = {}): Person => ({
  id,
  name: id,
  login: id,
  administrator: false,
  revision: 1,
  email: "",
  teamIds: [],
  rules: [],
  effective: [],
  ...patch,
});
const team = (id: string, sectorId: string, rights: string[]): Team => ({
  id,
  name: id,
  sectorId,
  rights,
  revision: 1,
  memberIds: [],
  memberNames: [],
  schedule: null,
});
const profile = (id: string, scope: Profile["scope"], rights: string[]): Profile => ({
  id,
  name: "Perfil " + id,
  description: "",
  scope,
  rights,
  revision: 1,
  members: 0,
});
const directory = (patch: Partial<Directory>): Directory => ({
  capabilities: [],
  teams: [],
  profiles: [],
  sectors: [],
  modules: [],
  ...patch,
});

describe("cadastro", () => {
  const ana = person("ana", { profileId: "p2", teamIds: ["pintura", "montagem"] });
  const bia = person("bia", { profileId: "p1", teamIds: ["corte"] });
  const caio = person("caio", { profileId: null, teamIds: ["montagem"] });
  const dir = directory({
    profiles: [profile("p1", "unit", []), profile("p2", "sectors", [])],
    teams: [team("corte", "s1", []), team("montagem", "s1", []), team("pintura", "s2", [])],
  });

  test("rótulos do escopo", () => {
    expect(scopeLabels).toEqual({ sectors: "Só nos setores das equipes da pessoa", unit: "Unidade inteira" });
  });

  test("perfil e equipes da pessoa", () => {
    expect(profileName(dir, ana)).toBe("Perfil p2");
    expect(profileName(dir, caio)).toBeUndefined();
    expect(profileName(dir, bia)).toBe("Perfil p1");
    expect(teamNames(dir, ana)).toBe("montagem, pintura");
    expect(teamNames(dir, person("eva"))).toBe("");
  });

  test("seleção de ids", () => {
    expect(toggledIds(["a", "b"], "c")).toEqual(["a", "b", "c"]);
    expect(toggledIds(["a", "b", "c"], "b")).toEqual(["a", "c"]);
  });

  /** Dia na fábrica, R1-02: a ação e o campo vêm com o Consultar do módulo; sem o Consultar, as ações e os campos saem. */
  test("a ação ou o campo marca o Consultar do módulo, e desmarcar o Consultar tira as ações e os campos", () => {
    const board: AccessModule = {
      id: "board",
      name: "Kanban",
      bySector: true,
      actions: (["board.open", "board.report", "board.reverse"] as const).map((key) => ({
        ...{ key, label: key, bySector: true },
        requires: key === "board.open" ? [] : ["board.open"],
      })),
      fields: [{ key: "board.data.costs", label: "Custos", bySector: true, requires: ["board.open"] }],
    };
    expect(toggledRight(board, ["x"], "board.report")).toEqual(["x", "board.report", "board.open"]);
    expect(toggledRight(board, ["board.open"], "board.report")).toEqual(["board.open", "board.report"]);
    expect(toggledRight(board, ["board.open", "board.report"], "board.report")).toEqual(["board.open"]);
    expect(toggledRight(board, [], "board.data.costs")).toEqual(["board.data.costs", "board.open"]);
    expect(toggledRight(board, ["board.open", "board.data.costs"], "board.data.costs")).toEqual(["board.open"]);
    expect(toggledRight(board, [], "board.open")).toEqual(["board.open"]);
    const all = ["board.open", "board.report", "board.reverse", "board.data.costs", "x"];
    expect(toggledRight(board, all, "board.open")).toEqual(["x"]);
  });

  /**
   * Terceiro dia, T1-06: na unidade inteira, "Lançar estoque" só vale com os campos do Estoque; marcá-la marca o que ela
   * exige, e desmarcar um campo exigido a tira.
   */
  test("a ação que grava registros completos marca junto os campos que exige, e desmarcar um deles a tira", () => {
    const stock: AccessModule = {
      id: "stock",
      name: "Estoque",
      bySector: false,
      actions: [
        { key: "stock.open", label: "Consultar", bySector: false, requires: [] },
        {
          key: "stock.write",
          label: "Lançar estoque",
          bySector: false,
          requires: ["stock.open", "stock.data.costs", "stock.data.people"],
        },
      ],
      fields: (["stock.data.costs", "stock.data.people"] as const).map((key) => ({
        ...{ key, label: key, bySector: false },
        requires: ["stock.open"],
      })),
    };
    const whole = ["stock.write", "stock.open", "stock.data.costs", "stock.data.people"];
    expect(toggledRight(stock, [], "stock.write")).toEqual(whole);
    expect(toggledRight(stock, ["stock.open", "stock.data.costs"], "stock.write")).toEqual([
      "stock.open",
      "stock.data.costs",
      "stock.write",
      "stock.data.people",
    ]);
    expect(toggledRight(stock, whole, "stock.data.people")).toEqual(["stock.open", "stock.data.costs"]);
    expect(toggledRight(stock, whole, "stock.write")).toEqual(["stock.open", "stock.data.costs", "stock.data.people"]);
    expect(toggledRight(stock, whole, "stock.open")).toEqual([]);
  });

  /** Terceiro dia, Q2-08: "Consultar integrantes" e "Nomes dos responsáveis" do Equipe se marcam e se desmarcam em par. */
  test("a consulta da Equipe e o campo dos nomes são um par: marcar um marca o outro, e desmarcar um tira o outro", () => {
    const team: AccessModule = {
      id: "team",
      name: "Pessoas do setor",
      bySector: true,
      actions: [{ key: "team.open", label: "Consultar integrantes", bySector: true, requires: ["team.data.people"] }],
      fields: [{ key: "team.data.people", label: "Nomes dos responsáveis", bySector: true, requires: ["team.open"] }],
    };
    expect(toggledRight(team, [], "team.open")).toEqual(["team.open", "team.data.people"]);
    expect(toggledRight(team, [], "team.data.people")).toEqual(["team.data.people", "team.open"]);
    expect(toggledRight(team, ["team.open", "team.data.people"], "team.data.people")).toEqual([]);
    expect(toggledRight(team, ["team.open", "team.data.people"], "team.open")).toEqual([]);
  });
});

describe("regras de acesso", () => {
  const rules: Rule[] = [
    { key: "board.open", sectorId: "s1", decision: "deny" },
    { key: "stock.open", sectorId: null, decision: "allow" },
  ];

  test("applyRule substitui só a regra do mesmo escopo", () => {
    expect(applyRule(rules, "board.open", "s1", "allow")).toEqual([
      rules[1],
      { key: "board.open", sectorId: "s1", decision: "allow" },
    ]);
    expect(applyRule(rules, "board.open", null, "deny")).toEqual([
      ...rules,
      { key: "board.open", sectorId: null, decision: "deny" },
    ]);
    expect(applyRule(rules, "board.open", "s1", "")).toEqual([rules[1]]);
    expect(applyRule(rules, "stock.open", null, "x")).toEqual([rules[0]]);
  });

  test("isAllowed usa a exceção da mesma permissão e setor, senão a base", () => {
    expect(isAllowed(rules, "board.open", "s1", true)).toBe(false);
    expect(isAllowed(rules, "board.open", null, true)).toBe(true);
    expect(isAllowed(rules, "board.open", "s2", false)).toBe(false);
    expect(isAllowed(rules, "stock.open", null, false)).toBe(true);
    expect(isAllowed(rules, "team.open", null, true)).toBe(true);
    expect(isAllowed(rules, "team.open", null, false)).toBe(false);
  });

  /**
   * Terceiro dia, T1-01: na ficha da pessoa, a caixa marca o que exige e desmarca o que a exige no mesmo alcance, e só
   * grava a regra das caixas que mudaram, sobre o que o perfil e as equipes dão.
   */
  test("na ficha da pessoa, a caixa marca o que exige e desmarca o que a exige, só nas regras que mudam", () => {
    const board: AccessModule = {
      id: "board",
      name: "Kanban",
      bySector: true,
      actions: [
        { key: "board.open", label: "Consultar", bySector: true, requires: [] },
        { key: "board.report", label: "Apontar", bySector: true, requires: ["board.open"] },
      ],
      fields: [{ key: "board.data.costs", label: "Custos", bySector: true, requires: ["board.open"] }],
    };
    const rule = (key: Rule["key"], sectorId: string | null, decision: "allow" | "deny"): Rule => ({
      key,
      sectorId,
      decision,
    });
    const report = { key: "board.report", sectorId: "s1" } as const;
    expect(toggledRules(board, [], report, () => false)).toEqual([
      rule("board.open", "s1", "allow"),
      rule("board.report", "s1", "allow"),
    ]);
    expect(toggledRules(board, [], report, (key) => key === "board.open")).toEqual([
      rule("board.report", "s1", "allow"),
    ]);
    const kept = rule("stock.open", null, "allow");
    expect(toggledRules(board, [kept], { key: "board.open", sectorId: null }, () => true)).toEqual([
      kept,
      rule("board.open", null, "deny"),
      rule("board.report", null, "deny"),
      rule("board.data.costs", null, "deny"),
    ]);
    const granted = [rule("board.open", "s1", "allow"), rule("board.report", "s1", "allow")];
    expect(toggledRules(board, granted, { key: "board.open", sectorId: "s1" }, () => false)).toEqual([]);
  });

  test("setAllowed grava só a diferença para a base", () => {
    const scope = { key: "team.open", sectorId: "s1" } as const;
    expect(setAllowed(rules, scope, true, true)).toEqual(rules);
    expect(setAllowed(rules, scope, true, false)).toEqual([
      ...rules,
      { key: "team.open", sectorId: "s1", decision: "allow" },
    ]);
    expect(setAllowed(rules, scope, false, true)).toEqual([
      ...rules,
      { key: "team.open", sectorId: "s1", decision: "deny" },
    ]);
    expect(setAllowed(rules, { key: "board.open", sectorId: "s1" }, false, false)).toEqual([rules[1]]);
  });

  test("acesso herdado de equipes e perfil", () => {
    const dir = directory({
      teams: [team("t1", "s1", ["board.open"]), team("t2", "s2", [])],
      profiles: [profile("unit", "unit", ["k"]), profile("sec", "sectors", ["k"])],
    });
    expect(inherited(dir, { teamIds: [], profileId: "unit" }, "k", "s9")).toBe(true);
    expect(inherited(dir, { teamIds: [], profileId: "sec" }, "k", null)).toBe(false);
    expect(inherited(dir, { teamIds: ["t2"], profileId: "sec" }, "k", "s2")).toBe(true);
    expect(inherited(dir, { teamIds: ["t2"], profileId: "sec" }, "k", "s1")).toBe(false);
    // Revalidação RAN01: na unidade inteira só vale o perfil da unidade; a equipe e o perfil por setor valem no setor.
    expect(inherited(dir, { teamIds: ["t2"], profileId: "sec" }, "k", null)).toBe(false);
    expect(inherited(dir, { teamIds: ["t1"], profileId: "unit" }, "k", null)).toBe(true);
    expect(inherited(dir, { teamIds: ["t1"], profileId: "unit" }, "z", null)).toBe(false);
    expect(inherited(dir, { teamIds: ["t1"] }, "board.open", null)).toBe(false);
    expect(inherited(dir, { teamIds: ["t1"] }, "board.open", "s1")).toBe(true);
    expect(inherited(dir, { teamIds: ["t1"] }, "board.open", "s2")).toBe(false);
    expect(inherited(dir, { teamIds: ["t2"] }, "board.open", null)).toBe(false);
    // Num setor, a regra pessoal da unidade vem antes do que a equipe e o perfil dão, como no servidor.
    const unit = (decision: Rule["decision"]): Rule[] => [{ key: "board.open", sectorId: null, decision }];
    expect(inherited(dir, { teamIds: [], rules: unit("allow") }, "board.open", "s2")).toBe(true);
    expect(inherited(dir, { teamIds: ["t1"], rules: unit("deny") }, "board.open", "s1")).toBe(false);
    expect(inherited(dir, { teamIds: [], rules: unit("allow") }, "board.open", null)).toBe(false);
  });

  /** Revalidação R2AN03: num setor só se marcam os módulos que abrem por setor, como na ficha e no menu. */
  test("num setor só aparecem os módulos que abrem por setor", () => {
    const module = (id: string, bySector: boolean) => ({ id, name: id, bySector, actions: [], fields: [] });
    const dir = directory({ modules: [module("board", true), module("stock", false), module("admin", false)] });
    expect(scopedModules(dir, null).map((m) => m.id)).toEqual(["board", "stock"]);
    expect(scopedModules(dir, "s1").map((m) => m.id)).toEqual(["board"]);
  });

  /** Revalidação R3AN01: num setor só aparecem as ações e os campos que valem no setor. */
  test("num setor só aparecem as permissões que valem por setor", () => {
    const option = (key: Rule["key"], bySector: boolean) => ({ key, label: key, bySector, requires: [] });
    const orders = {
      id: "orders",
      name: "Ordens",
      bySector: true,
      actions: [option("orders.open", true), option("orders.create", false)],
      fields: [option("orders.data.costs", true), option("orders.data.people", false)],
    };
    const dir = directory({ modules: [orders] });
    expect(scopedModules(dir, null)).toEqual([orders]);
    const [inSector] = scopedModules(dir, "s1");
    expect(inSector.actions.map((a) => a.key)).toEqual(["orders.open"]);
    expect(inSector.fields.map((f) => f.key)).toEqual(["orders.data.costs"]);
  });
});

test("mensagens de erro da administração", () => {
  const fallback = "O servidor não confirmou a operação. Confira os dados antes de reenviar.";
  const status = (code: number) => new ApiError(code);
  expect(administrationError(status(503), "people")).toBe(
    "O servidor não confirmou a operação. Confira o cadastro antes de tentar novamente. Se o problema persistir, peça à administração para verificar o serviço de identidades.",
  );
  expect(administrationError(status(503), "teams")).toBe(fallback);
  // Outra gravação segurou a trava: nada foi gravado, e a frase do servidor diz o que fazer.
  const busy = "Outra pessoa está gravando os mesmos dados; tente de novo.";
  for (const kind of ["people", "teams", "profiles", "sectors"] as const)
    expect(administrationError(new ApiError(503, busy), kind)).toBe(busy);
  expect(administrationError(new ApiError(503, "Diretório de identidades indisponível."), "teams")).toBe(fallback);
  expect(administrationError(status(409), "profiles")).toBe(
    "Os dados mudaram ou já existe um cadastro com essas informações. Confira a ficha atual antes de salvar novamente.",
  );
  expect(administrationError(status(409), "sectors", "delete")).toBe(
    "Setor em uso: ainda há regra pessoal ou função ligada a ele.",
  );
  expect(administrationError(status(409), "sectors")).toMatch(/^Os dados mudaram/);
  expect(administrationError(status(409), "teams", "delete")).toMatch(/^Os dados mudaram/);
  expect(administrationError(status(400), "sectors", "delete")).toBe("Confira os dados informados e tente novamente.");
  expect(administrationError(status(400), "people")).toBe("Confira os dados informados e tente novamente.");
  expect(administrationError(status(401), "people")).toBe("Acesso negado.");
  expect(administrationError(status(403), "teams")).toBe("Acesso negado.");
  expect(administrationError(status(500), "people")).toBe(fallback);
  expect(administrationError(new Error("rede"), "people")).toBe(fallback);
  // Revalidação RAN02: o cadastro que outra sessão já excluiu não cai na mensagem genérica.
  expect(administrationError(status(404), "teams")).toBe(
    "O cadastro não existe mais. Recarregue os cadastros para ver a lista atual.",
  );
});

/** Varredura V05: a recusa do servidor diz o motivo; o texto da tela fica só quando ele não vem. */
test.each([
  [409, "profiles", "Já existe um perfil com esse nome."],
  [409, "people", "Login ou e-mail em uso."],
  [400, "people", "E-mail inválido."],
  [400, "people", "Use uma senha temporária diferente do login."],
  [400, "sectors", "Use letras ou números no nome do setor."],
  [409, "teams", "Já existe uma equipe com esse nome nesse setor."],
  [409, "sectors", "Setor em uso por equipes ou regras pessoais."],
  [404, "sectors", "Setor não encontrado."],
] as const)("a recusa %i em %s mostra o motivo do servidor: %s", (code, kind, reason) => {
  expect(
    administrationError(new ApiError(code, reason), kind, kind === "sectors" && code === 409 ? "delete" : undefined),
  ).toBe(reason);
});

test("rótulo da ação ou a própria chave", () => {
  expect(actionLabel("production.read")).toBe("Consultar produção");
  expect(actionLabel("access.operations")).toBe("Administrar permissões operacionais");
  expect(actionLabel("x.y")).toBe("x.y");
});

test("iniciais ignoram partículas depois do primeiro nome", () => {
  expect(initials("Ana Maria")).toBe("AM");
  expect(initials("Da Silva Souza")).toBe("DS");
  expect(initials("joão da silva")).toBe("JS");
  expect(initials("Davi Dantas Souza")).toBe("DD");
  expect(initials("Maria Arruda Souza")).toBe("MA");
  expect(initials("Élio")).toBe("É");
  expect(initials("123")).toBe("");
  expect(initials("")).toBe("");
});
