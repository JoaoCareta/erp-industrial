import React from "react";
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { UserAdministration } from "../packages/access/src";
import { PeopleOverview } from "../packages/access/src/components/PeopleDirectory";
import type { Administration } from "../packages/access/src/components/useAdministration";
import type { Directory } from "../packages/access/src/domain/administration";
import { ApiError, type ApiClient } from "../packages/shared/src/api/http";
import { PlantSessionContext, type Sector } from "../packages/shared/src/session/PlantSession";
import { renderWithPlant } from "./support/renderWithPlant";
import { checkNotNull } from "./support/checkNotNull";
import { settled } from "./support/settled";

afterEach(cleanup);

const directory = {
  capabilities: [
    "people.write",
    "people.delete",
    "people.preview",
    "people.delegate",
    "teams.write",
    "teams.delete",
    "profiles.write",
    "profiles.delete",
    "sectors.write",
  ],
  people: [
    {
      id: "p1",
      name: "Maria",
      login: "maria",
      administrator: false,
      revision: 1,
      teamIds: ["t1"],
      rules: [],
      effective: [],
    },
  ],
  teams: [
    {
      id: "t1",
      name: "Pintura das placas",
      sectorId: "s1",
      revision: 2,
      rights: ["board.open"],
      memberIds: ["p1"],
      memberNames: ["Maria"],
      schedule: null,
    },
  ],
  profiles: [
    {
      id: "pr1",
      name: "Produção",
      description: "Vê as OS do setor e aponta o que produziu.",
      scope: "sectors",
      rights: ["board.data.costs"],
      revision: 1,
      members: 0,
    },
  ],
  sectors: [{ id: "s1", name: "Pintura", productionStep: true, parameters: [] }],
  modules: [
    {
      id: "board",
      name: "Kanban",
      bySector: true,
      actions: [{ key: "board.open", label: "Consultar", bySector: true, requires: [] }],
      fields: [{ key: "board.data.costs", label: "Custos", bySector: true, requires: ["board.open"] }],
    },
  ],
};
type Listed = { people: { id: string }[] };
/** O diretório de teste traz as pessoas; o servidor as entrega pela lista paginada e pela ficha de cada uma. */
function routed(value: unknown, path: string, method?: string) {
  if (!value || typeof value !== "object" || !("people" in value) || (method && method !== "GET")) return value;
  const { people, ...rest } = value as Listed;
  const person = /^user-administration\/people\/([^/?]+)$/.exec(path);
  if (person) return people.find((p) => p.id === decodeURIComponent(person[1]));
  if (path.startsWith("user-administration/people")) return { items: people, next: null };
  return rest;
}
function server(response: (path: string, method?: string, data?: unknown) => unknown = () => directory) {
  return vi.fn(async (path: string, method?: string, data?: unknown) =>
    routed(response(path, method, data), path, method),
  );
}

/** A aba de cada cadastro. */
const tabs: Record<string, string> = { equipes: "Equipes e setores", perfis: "Perfis" };
const inDialog = (name: RegExp) => fireEvent.click(within(screen.getByRole("dialog")).getByRole("button", { name }));
/** A janela da exclusão: o botão vermelho confirma, o outro mantém o cadastro. */
const confirmDeletion = () => inDialog(/^Excluir /);
const keep = () => inDialog(/^Manter /);

test("não apresenta cadastros, prévias ou operações quando a leitura falha", async () => {
  const api = server(() => {
    throw Error();
  });
  renderWithPlant(<UserAdministration />, { api: api });
  await screen.findByText("Não foi possível carregar os usuários e as equipes.");
  expect(screen.queryByRole("button", { name: "Cadastrar usuário" })).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Tentar novamente" }));
  await waitFor(() => expect(api).toHaveBeenCalledTimes(2));
});

test("sincroniza o perfil e o controle Administrador, preserva as regras por setor e espera confirmação", async () => {
  const api = server((path, method) =>
    path === "user-administration/people" && method === "POST" ? { id: "id-do-servidor" } : directory,
  );
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("button", { name: "Cadastrar usuário" }));
  fireEvent.change(screen.getByLabelText("Nome"), { target: { value: "  Miguel  " } });
  fireEvent.change(screen.getByLabelText("Login"), { target: { value: "miguel" } });
  const password = screen.getByLabelText<HTMLInputElement>("Senha temporária");
  expect(password.validity.valueMissing).toBe(true);
  fireEvent.change(password, { target: { value: "Senha-de-teste-01" } });
  // Dia na fábrica A1-21: "Tipo de acesso" é o único controle de administrador; a caixa do pé do formulário saiu.
  expect(screen.queryByRole("checkbox", { name: "Administrador" })).toBeNull();
  fireEvent.change(screen.getByLabelText("Tipo de acesso"), { target: { value: "admin" } });
  expect(screen.queryByLabelText("Perfil")).toBeNull();
  expect(screen.getByText("Concede acesso total ao ERP e permite nomear outros administradores.")).toBeDefined();
  fireEvent.change(screen.getByLabelText("Tipo de acesso"), { target: { value: "custom" } });
  expect(screen.getByLabelText("Perfil")).toBeDefined();
  fireEvent.change(screen.getByLabelText("Aplicar aos registros de"), { target: { value: "s1" } });
  const view = screen.getByLabelText<HTMLInputElement>("Kanban · Consultar");
  expect(view.checked).toBe(false);
  fireEvent.click(screen.getByLabelText("Pintura das placas"));
  expect(view.checked).toBe(true);
  fireEvent.click(screen.getByLabelText("Kanban · Custos"));
  fireEvent.click(screen.getByRole("button", { name: "Salvar usuário" }));
  await waitFor(() =>
    expect(
      api.mock.calls.some(
        ([path, method, data]) =>
          path === "user-administration/people" &&
          method === "POST" &&
          JSON.stringify(data).includes('"name":"Miguel"') &&
          JSON.stringify((data as { rules: unknown }).rules) ===
            JSON.stringify([{ key: "board.data.costs", sectorId: "s1", decision: "allow" }]),
      ),
    ).toBe(true),
  );
  expect(api.mock.calls.find(([, method]) => method === "POST")?.[2]).toMatchObject({
    temporaryPassword: "Senha-de-teste-01",
  });
  // A ficha nova vem do servidor, pelo id que ele escolheu, e não do formulário nem da chave enviada.
  await waitFor(() =>
    expect(api).toHaveBeenCalledWith("user-administration/people/id-do-servidor", "GET", undefined, expect.anything()),
  );
  expect(screen.queryByRole("heading", { name: "Miguel" })).toBeNull();
});

/** Dia na fábrica A1-15: o campo para no 64º caractere, o mesmo limite da dica e do servidor. */
test("o login aceita até 64 caracteres, como a regra", async () => {
  renderWithPlant(<UserAdministration />, { api: server() });
  fireEvent.click(await screen.findByRole("button", { name: "Cadastrar usuário" }));
  expect(screen.getByLabelText<HTMLInputElement>("Login").maxLength).toBe(64);
  await settled();
});

/** Dia na fábrica A1-14: a ficha diz onde vale cada ação; a negação num setor aparece numa linha à parte. */
test("o acesso efetivo mostra cada ação com os setores onde ela vale", async () => {
  const effective = [
    { moduleId: "board", access: "Consultar", scope: "Embalagem, Montagem" },
    { moduleId: "board", access: "Apontar produção", scope: "Montagem" },
  ];
  renderWithPlant(<UserAdministration />, {
    api: server(() => ({ ...directory, people: [{ ...directory.people[0], effective }] })),
  });
  const kanban = await screen.findByText("Kanban", { selector: ".ua-effective dt" });
  const row = within(checkNotNull(kanban.parentElement, "linha do Kanban"));
  expect(row.getAllByRole("definition").map((dd) => dd.textContent)).toEqual([
    "ConsultarEmbalagem, Montagem",
    "Apontar produçãoMontagem",
  ]);
  expect(screen.getAllByText("Kanban", { selector: ".ua-effective dt" })).toHaveLength(1);
});

/**
 * Dia na fábrica A1-13: a recusa do servidor marca o campo que ela cita e sai quando ele é corrigido; recarregar os
 * cadastros não resolve uma recusa de validação, então o botão não aparece.
 */
test.each([
  [400, "Nome inválido.", ["Nome"]],
  [409, "Login em uso.", ["Login"]],
  [409, "E-mail em uso.", ["E-mail"]],
  [409, "Login ou e-mail em uso.", ["Login", "E-mail"]],
  [400, "Use uma senha temporária diferente do login.", ["Senha temporária"]],
])(
  "a recusa %i %s marca o campo dela, sem Recarregar cadastros, e sai quando o campo muda",
  async (status, refusal, marked) => {
    const api = server((_path, method) => {
      if (method === "PUT") throw new ApiError(status, refusal);
      return directory;
    });
    renderWithPlant(<UserAdministration />, { api });
    fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
    fireEvent.click(screen.getByRole("button", { name: "Salvar alterações" }));
    expect((await screen.findByRole("alert")).textContent).toBe(refusal);
    const fields = ["Nome", "Login", "E-mail", "Senha temporária"];
    const invalid = fields.filter((label) =>
      screen.getByLabelText(label, { exact: true }).getAttribute("aria-invalid"),
    );
    expect(invalid).toEqual(marked);
    expect(screen.queryByRole("button", { name: "Recarregar cadastros" })).toBeNull();
    fireEvent.input(screen.getByLabelText(marked[0], { exact: true }), { target: { value: "maria.souza@x.example" } });
    expect(screen.queryByRole("alert")).toBeNull();
    expect(
      fields.filter((label) => screen.getByLabelText(label, { exact: true }).getAttribute("aria-invalid")),
    ).toEqual([]);
  },
);

test("o nome do usuário acima de 128 caracteres fica inteiro no campo, marcado, e não é enviado", async () => {
  const api = server(() => directory);
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  const name = screen.getByLabelText("Nome", { exact: true });
  fireEvent.change(name, { target: { value: "n".repeat(129) } });
  fireEvent.click(screen.getByRole("button", { name: "Salvar alterações" }));
  expect((name as HTMLInputElement).value).toHaveLength(129);
  expect(name.getAttribute("aria-invalid")).toBe("true");
  expect(screen.getByRole("alert").textContent).toContain("Use até 128 caracteres.");
  expect(api.mock.calls.some(([, method]) => method === "PUT")).toBe(false);
});

/** Validação da auditoria de UI: a bolha do navegador cobria a recusa da tela no primeiro campo. */
test("o usuário em branco é recusado só pela tela, sob cada campo, com o foco no primeiro", async () => {
  const api = server();
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("button", { name: "Cadastrar usuário" }));
  const save = screen.getByRole<HTMLButtonElement>("button", { name: "Salvar usuário" });
  expect(save.form?.noValidate).toBe(true);
  fireEvent.click(save);
  const refused = () => screen.queryAllByRole("alert").map((alert) => alert.textContent);
  expect(refused()).toEqual([
    "Informe o nome do usuário. Use até 128 caracteres.",
    "Use no login de 3 a 64 letras minúsculas sem acento, números, ponto, hífen ou sublinhado.",
    "Informe uma senha temporária de 12 a 128 caracteres.",
  ]);
  const name = screen.getByLabelText("Nome", { exact: true });
  expect(document.activeElement).toBe(name);
  fireEvent.input(name, { target: { value: "Ana" } });
  fireEvent.click(save);
  expect(refused()).toHaveLength(2);
  expect(document.activeElement).toBe(screen.getByLabelText("Login", { exact: true }));
  expect(posted(api)).toEqual([]);
  await settled();
});

test("o perfil em branco diz de uma vez o nome e os acessos que faltam, com o foco no nome", async () => {
  const api = server();
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("tab", { name: "Perfis" }));
  fireEvent.click(screen.getByRole("button", { name: "Criar perfil" }));
  fireEvent.click(screen.getByRole("button", { name: "Salvar perfil" }));
  expect(screen.getAllByRole("alert").map((alert) => alert.textContent)).toEqual([
    "Informe o nome do perfil.",
    "Marque ao menos um acesso.",
  ]);
  expect(document.activeElement).toBe(screen.getByLabelText("Nome do perfil"));
  expect(posted(api)).toEqual([]);
  await settled();
});

test("indica o campo inválido e mantém o foco no aviso de uma edição recusada", async () => {
  const api = server((_path, method) => {
    if (method === "PUT") throw new ApiError(503);
    return directory;
  });
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  const name = screen.getByLabelText("Nome", { exact: true });
  const save = screen.getByRole("button", { name: "Salvar alterações" });
  fireEvent.change(name, { target: { value: "   " } });
  fireEvent.click(save);
  expect(screen.getByRole("alert").textContent).toContain("Informe o nome do usuário.");
  expect(name.getAttribute("aria-invalid")).toBe("true");
  expect(api.mock.calls.some(([, method]) => method === "PUT")).toBe(false);
  fireEvent.input(name, { target: { value: "Nome revisado" } });
  expect(screen.queryByRole("alert")).toBeNull();
  fireEvent.click(save);
  const alert = await screen.findByRole("alert");
  expect(document.activeElement).toBe(alert);
  expect(save.compareDocumentPosition(alert) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  expect((name as HTMLInputElement).value).toBe("Nome revisado");
});

test("carrega a visão do operador do servidor e confirma exclusão com o nome histórico", async () => {
  const api = server((path) =>
    path.endsWith("/preview")
      ? {
          available: true,
          lanes: [
            { name: "Pintura", cards: [{ order: "OS-11", label: "Placas", fields: [] }] },
            { name: "Pintura", product: true, cards: [] },
          ],
        }
      : directory,
  );
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("button", { name: "Ver Kanban como Maria" }));
  const preview = await screen.findByRole("region", { name: "Kanban de Maria" });
  expect(within(preview).getByText("OS-11")).toBeDefined();
  expect(within(preview).queryByText("Custos")).toBeNull();
  expect(
    within(preview)
      .getAllByRole("heading", { level: 3 })
      .map((h) => h.textContent),
  ).toEqual(["Pintura", "Pintura (produto)"]);
  fireEvent.click(screen.getByRole("button", { name: "Voltar à ficha" }));
  fireEvent.click(await screen.findByRole("button", { name: "Excluir usuário" }));
  expect(confirmationText("Excluir Maria?")).toEqual([
    "A conta perde o acesso ao ERP. O que a pessoa registrou continua, com o nome “Maria (Removido)”.",
  ]);
  expect(api.mock.calls.some(([, method]) => method === "DELETE")).toBe(false);
  confirmDeletion();
  await waitFor(() =>
    expect(
      api.mock.calls.some(
        ([path, method, body]) =>
          path === "user-administration/people/p1?revision=1" && method === "DELETE" && body === undefined,
      ),
    ).toBe(true),
  );
});

test("quem vem de Gerenciar equipes ou Cadastrar horários cai direto na aba das equipes", async () => {
  renderWithPlant(<UserAdministration tab="teams" />, { api: server() });
  const tab = await screen.findByRole("tab", { name: "Equipes e setores" });
  expect(tab.getAttribute("aria-selected")).toBe("true");
});

/**
 * Varredura V02 e terceiro dia, T1-04: a busca de integrante acima do limite do servidor é recusada pela tela, com o motivo
 * e o campo marcado, sem ir ao servidor nem dizer que ninguém foi encontrado; a equipe fica de pé.
 */
test("a busca de integrante acima do limite é recusada pela tela, sem ir ao servidor, e mantém a equipe", async () => {
  const reason = "Busque com até 100 caracteres.";
  const api = server();
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  fireEvent.click(screen.getByRole("button", { name: "Editar equipe" }));
  await screen.findByLabelText("Maria");
  const search = screen.getByLabelText<HTMLInputElement>("Buscar integrante");
  fireEvent.change(search, { target: { value: "m".repeat(101) } });
  expect(screen.getByRole("alert").textContent).toBe(reason);
  expect(search.getAttribute("aria-invalid")).toBe("true");
  expect(screen.queryByText("Nenhuma pessoa encontrada.")).toBeNull();
  expect(screen.queryByText("Consultando pessoas…")).toBeNull();
  expect(screen.getByRole("button", { name: "Salvar equipe" })).toBeDefined();
  expect(search.value).toHaveLength(101);
  await act(() => new Promise<void>((done) => void setTimeout(done, 350)));
  expect(api.mock.calls.filter(([path]) => String(path).includes("?q="))).toEqual([]);
  fireEvent.change(search, { target: { value: "m".repeat(100) } });
  await waitFor(() => expect(screen.queryByRole("alert")).toBeNull());
  expect(search.getAttribute("aria-invalid")).toBeNull();
  await waitFor(() =>
    expect(api.mock.calls.map(([path]) => path)).toContain("user-administration/people?q=" + "m".repeat(100)),
  );
  await settled();
});

/** Varredura V02: a busca de pessoa que o servidor recusa mostra só o motivo, sem dizer que ninguém foi encontrado. */
test("a busca de pessoa recusada mostra o motivo e não a lista vazia", async () => {
  const reason = "Busca recusada pelo servidor.";
  const api = server((path) => {
    if (path.startsWith("user-administration/people?q=m")) throw new ApiError(400, reason);
    return directory;
  });
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.change(await screen.findByLabelText("Buscar pessoa"), { target: { value: "mm" } });
  expect(await screen.findByText(reason)).toBeDefined();
  expect(screen.queryByText("Nenhuma pessoa encontrada.")).toBeNull();
  expect(screen.getByLabelText("Buscar pessoa").getAttribute("aria-invalid")).toBe("true");
});

/** Terceiro dia, T1-04: a busca de pessoa acima do limite do servidor é recusada pela tela, sem ir ao servidor. */
test("a busca de pessoa acima do limite é recusada pela tela, com o campo marcado, sem ir ao servidor", async () => {
  const api = server();
  renderWithPlant(<UserAdministration />, { api: api });
  const search = await screen.findByLabelText<HTMLInputElement>("Buscar pessoa");
  fireEvent.change(search, { target: { value: "  " + "m".repeat(101) + " " } });
  expect(screen.getByRole("alert").textContent).toBe("Busque com até 100 caracteres.");
  expect(search.getAttribute("aria-invalid")).toBe("true");
  expect(screen.queryByText("Nenhuma pessoa encontrada.")).toBeNull();
  expect(screen.queryByText("Consultando pessoas…")).toBeNull();
  await act(() => new Promise<void>((done) => void setTimeout(done, 350)));
  expect(api.mock.calls.filter(([path]) => String(path).includes("?q="))).toEqual([]);
  await settled();
});

/** Dia na fábrica A1-19: o cartão da equipe diz quem está nela, em ordem de nome, como a documentação promete. */
test("o cartão da equipe lista os integrantes pelo nome", async () => {
  const teams = [
    { ...directory.teams[0], memberIds: ["p1", "p2"], memberNames: ["Paulo", "Ana Souza"] },
    {
      id: "t2",
      name: "Corte",
      sectorId: "s1",
      revision: 1,
      rights: [],
      memberIds: [],
      memberNames: [],
      schedule: null,
    },
  ];
  renderWithPlant(<UserAdministration />, { api: server(() => ({ ...directory, teams })) });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  const card = (name: string) =>
    within(checkNotNull(screen.getByRole("heading", { name }).closest("section"), "cartão da equipe " + name));
  expect(card("Pintura das placas").getByText("2 pessoas: Ana Souza, Paulo")).toBeDefined();
  expect(card("Corte").getByText("Sem integrantes")).toBeDefined();
  await settled();
});

test("edita integrantes e acessos de equipe, cria e confirma a exclusão separadamente", async () => {
  const api = server();
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  fireEvent.click(screen.getByRole("button", { name: "Editar equipe" }));
  fireEvent.click(await screen.findByLabelText("Maria"));
  fireEvent.click(screen.getByLabelText("Custos"));
  fireEvent.click(screen.getByRole("button", { name: "Salvar equipe" }));
  await screen.findByRole("button", { name: "Editar equipe" });
  expect(api.mock.calls.find(([, method]) => method === "PUT")?.slice(0, 3)).toEqual([
    "user-administration/teams/t1",
    "PUT",
    {
      name: "Pintura das placas",
      sectorId: "s1",
      memberIds: [],
      rights: ["board.open", "board.data.costs"],
      revision: 2,
    },
  ]);
  fireEvent.click(screen.getByRole("button", { name: "Criar equipe" }));
  fireEvent.change(screen.getByLabelText("Nome da equipe"), { target: { value: "Pintura 2" } });
  fireEvent.change(screen.getByLabelText("Setor"), { target: { value: "s1" } });
  fireEvent.click(await screen.findByLabelText("Maria"));
  fireEvent.click(screen.getByRole("button", { name: "Salvar equipe" }));
  await screen.findByRole("button", { name: "Editar equipe" });
  expect(api.mock.calls.find(([, method]) => method === "POST")?.[2]).toMatchObject({
    name: "Pintura 2",
    id: expect.any(String),
    memberIds: ["p1"],
  });
  fireEvent.click(screen.getByRole("button", { name: "Excluir equipe" }));
  keep();
  expect(api.mock.calls.some(([, method]) => method === "DELETE")).toBe(false);
  fireEvent.click(screen.getByRole("button", { name: "Excluir equipe" }));
  confirmDeletion();
  await screen.findByRole("tab", { name: "Pessoas" });
  expect(api.mock.calls.find(([, method]) => method === "DELETE")).toEqual([
    "user-administration/teams/t1?revision=2",
    "DELETE",
  ]);
});

test("preserva o formulário na recusa e recarrega a ficha do servidor", async () => {
  const api = server((path, method) => {
    if (method === "PUT") throw new ApiError(409);
    return directory;
  });
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  fireEvent.change(screen.getByLabelText("Nome"), { target: { value: "Maria atualizada" } });
  fireEvent.click(screen.getByRole("button", { name: "Salvar alterações" }));
  await screen.findByRole("alert");
  expect((screen.getByLabelText("Nome") as HTMLInputElement).value).toBe("Maria atualizada");
  expect(api.mock.calls.find(([, method]) => method === "PUT")?.[2]).toMatchObject({
    name: "Maria atualizada",
    revision: 1,
  });
  fireEvent.click(screen.getByRole("button", { name: "Recarregar cadastros" }));
  await screen.findByRole("heading", { name: "Maria" });
});

test("edita o nome de quem tem login em branco e preserva as credenciais", async () => {
  const legacy = { ...directory.people[0], login: "" };
  const api = server(() => ({ ...directory, people: [legacy] }));
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  const login = screen.getByRole<HTMLInputElement>("textbox", { name: "Login", description: /manter o login atual/i });
  expect(login.value).toBe("");
  expect(login.checkValidity()).toBe(true);
  const password = screen.getByLabelText<HTMLInputElement>("Senha temporária");
  expect(password.value).toBe("");
  expect(password.required).toBe(false);
  fireEvent.change(screen.getByLabelText("Nome"), { target: { value: "Maria atualizada" } });
  fireEvent.click(screen.getByRole("button", { name: "Salvar alterações" }));
  await screen.findByRole("button", { name: "Editar usuário" });
  const payload = api.mock.calls.find(([, method]) => method === "PUT")?.[2];
  expect(payload).toMatchObject({ name: "Maria atualizada", login: "", revision: 1 });
  expect(payload).not.toHaveProperty("temporaryPassword");
});

test("envia a senha temporária digitada na edição e limpa o campo ao reabrir", async () => {
  const api = server();
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  const password = screen.getByLabelText<HTMLInputElement>("Senha temporária");
  expect(password.type).toBe("password");
  expect(password.autocomplete).toBe("new-password");
  expect(password.minLength).toBe(12);
  expect(password.maxLength).toBe(128);
  const temporaryPassword = " Senha de teste ";
  fireEvent.change(password, { target: { value: temporaryPassword } });
  fireEvent.click(screen.getByRole("button", { name: "Salvar alterações" }));
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  expect(api.mock.calls.find(([, method]) => method === "PUT")?.[2]).toMatchObject({
    login: "maria",
    revision: 1,
    temporaryPassword,
  });
  expect(screen.getByLabelText<HTMLInputElement>("Senha temporária").value).toBe("");
});

test("edita o e-mail de recuperação e avisa que a senha de um administrador é só dele", async () => {
  const admin = { ...directory.people[0], administrator: true, email: "maria@fabrica.example" };
  const api = server(() => ({ ...directory, people: [admin] }));
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  const email = screen.getByLabelText<HTMLInputElement>("E-mail");
  expect(email.type).toBe("email");
  expect(email.value).toBe("maria@fabrica.example");
  expect(screen.getByText(/só pode ser trocada por ele mesmo/)).toBeDefined();
  fireEvent.change(email, { target: { value: "  nova@fabrica.example " } });
  fireEvent.click(screen.getByRole("button", { name: "Salvar alterações" }));
  await screen.findByRole("button", { name: "Editar usuário" });
  expect(api.mock.calls.find(([, method]) => method === "PUT")?.[2]).toMatchObject({ email: "nova@fabrica.example" });
});

/** A recusa do servidor fica junto do campo que a causou, com a frase dele, até o campo mudar. */
test.each([
  [
    "Tipo de acesso",
    "custom",
    "Só a própria pessoa larga o papel de administrador. Peça a ela ou exclua a conta dela.",
  ],
  ["Tipo de acesso", "custom", "Esta é a única pessoa administradora. Dê o acesso a outra antes."],
  ["E-mail", "nova@fabrica.example", "Um administrador não altera o e-mail de outro administrador."],
])("a recusa sobre um administrador fica junto de %s até mudar (%s, %s)", async (label, value, reason) => {
  const admin = { ...directory.people[0], administrator: true, email: "maria@fabrica.example" };
  const api = server((_path, method) => {
    if (method === "PUT") throw new ApiError(409, reason);
    return { ...directory, people: [admin] };
  });
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  const field = screen.getByLabelText<HTMLInputElement | HTMLSelectElement>(label);
  fireEvent.change(field, { target: { value } });
  fireEvent.click(screen.getByRole("button", { name: "Salvar alterações" }));
  expect((await screen.findByRole("alert")).textContent).toBe(reason);
  const near = () => field.closest("form")?.querySelector(".ua-field-error");
  expect(field.getAttribute("aria-invalid")).toBe("true");
  expect(near()?.textContent).toBe(reason);
  expect(field.getAttribute("aria-describedby")).toContain(checkNotNull(near()?.closest("[id]")?.id, "id da recusa"));
  expect(field.closest("form")?.querySelectorAll("[aria-invalid]")).toHaveLength(1);
  if (label === "E-mail") fireEvent.input(field, { target: { value: "" } });
  else fireEvent.change(field, { target: { value: "admin" } });
  expect(field.getAttribute("aria-invalid")).toBeNull();
  expect(near()).toBeNull();
  expect(screen.queryByRole("alert")).toBeNull();
});

test("a exclusão da única pessoa administradora é recusada junto do botão, e a recusa não passa para a edição", async () => {
  const reason = "Esta é a única pessoa administradora. Dê o acesso a outra antes.";
  const api = server((_path, method) => {
    if (method === "DELETE") throw new ApiError(409, reason);
    return { ...directory, people: [{ ...directory.people[0], administrator: true }] };
  });
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("button", { name: "Excluir usuário" }));
  confirmDeletion();
  expect((await screen.findByRole("alert")).textContent).toBe(reason);
  const button = screen.getByRole("button", { name: "Excluir usuário", description: reason });
  expect(button.closest("section")?.querySelector(".ua-field-error")?.textContent).toBe(reason);
  fireEvent.click(screen.getByRole("button", { name: "Editar usuário" }));
  expect(screen.getByLabelText("Tipo de acesso").getAttribute("aria-invalid")).toBeNull();
});

test("avisa que o e-mail de um administrador é só dele", async () => {
  const api = server(() => ({ ...directory, people: [{ ...directory.people[0], administrator: true }] }));
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  expect(
    screen.getByRole("textbox", { name: "E-mail", description: /só pode ser trocado por ele mesmo/ }),
  ).toBeDefined();
});

test("respeita as capacidades recebidas, exibe o resumo e usa o estado negativo da prévia", async () => {
  const snapshot = {
    ...directory,
    capabilities: ["people.preview"],
    people: [{ ...directory.people[0], effective: [{ moduleId: "board", access: "Consultar", scope: "Pintura" }] }],
  };
  const api = server((path) => (path.endsWith("/preview") ? { available: false, lanes: [] } : snapshot));
  renderWithPlant(<UserAdministration />, { api: api });
  await screen.findByRole("heading", { name: "Maria" });
  expect(screen.getByText("Consultar")).toBeDefined();
  expect(screen.queryByRole("button", { name: "Editar usuário" })).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Ver Kanban como Maria" }));
  await screen.findByText("Esta pessoa não tem acesso ao Kanban.");
});

test("remove a exceção de todos os setores sem descartar a regra específica", async () => {
  const rules = [
    { key: "board.data.costs", sectorId: null, decision: "allow" },
    { key: "board.data.costs", sectorId: "s1", decision: "deny" },
  ];
  const api = server(() => ({ ...directory, people: [{ ...directory.people[0], rules }] }));
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  // Os ajustes pessoais são a exceção: ficam recolhidos, e o título diz quantos são.
  expect(screen.getByText(/Ajustar acessos deste usuário/).textContent).toContain("2 ajustes");
  expect(checkNotNull(screen.getByText(/Ajustar acessos deste usuário/).closest("details"), "bloco").open).toBe(false);
  const costs = screen.getByLabelText<HTMLInputElement>("Kanban · Custos");
  expect(costs.checked).toBe(true);
  fireEvent.click(costs);
  fireEvent.change(screen.getByLabelText("Aplicar aos registros de"), { target: { value: "s1" } });
  expect(costs.checked).toBe(false);
  fireEvent.click(screen.getByRole("button", { name: "Salvar alterações" }));
  await waitFor(() => expect(api.mock.calls.find(([, m]) => m === "PUT")?.[2]).toMatchObject({ rules: [rules[1]] }));
});

test("distingue cadastro vazio de operação indisponível", async () => {
  const api = server(() => ({ ...directory, teams: [], people: [] }));
  renderWithPlant(<UserAdministration />, { api: api });
  await screen.findByText("Nenhum usuário cadastrado.");
  fireEvent.click(screen.getByRole("button", { name: "Cadastrar usuário" }));
  expect(screen.getByText("Nenhuma equipe cadastrada.")).toBeDefined();
  fireEvent.click(screen.getByRole("button", { name: "Cancelar" }));
  fireEvent.click(screen.getByRole("tab", { name: "Equipes e setores" }));
  expect(screen.getByText("Nenhuma equipe cadastrada.")).toBeDefined();
  fireEvent.click(screen.getByRole("button", { name: "Criar equipe" }));
  await screen.findByText("Nenhuma pessoa encontrada.");
  fireEvent.click(screen.getByRole("button", { name: "Cancelar" }));
  fireEvent.click(screen.getByRole("tab", { name: "Pessoas" }));
  expect(screen.getByRole("heading", { name: "Pessoas e acessos" })).toBeDefined();
  await settled();
});

test("a prévia pode falhar e ser consultada novamente, com campos retornados pelo servidor", async () => {
  let failed = true;
  const api = server((path) => {
    if (!path.endsWith("/preview")) return directory;
    if (failed) {
      failed = false;
      throw Error();
    }
    return {
      available: true,
      lanes: [
        {
          name: "Em andamento",
          cards: [
            { order: "OS-11", label: "Placas", fields: [{ label: "Preço de referência · Loja", value: "R$ 55,90" }] },
          ],
        },
        { name: "Concluído", cards: [] },
      ],
    };
  });
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("button", { name: "Ver Kanban como Maria" }));
  await screen.findByText("Não foi possível carregar o Kanban de Maria.");
  fireEvent.click(screen.getByRole("button", { name: "Tentar novamente" }));
  // O valor que o servidor libera no setor da etapa aparece, como no cartão do Kanban da pessoa.
  await screen.findByText("Preço de referência · Loja · R$ 55,90");
  // O quadro usa as raias do Kanban: as das etapas e, em verde, a de concluído.
  const lane = (name: string) => screen.getByRole("heading", { name }).closest("section")?.dataset.tone;
  expect([lane("Em andamento"), lane("Concluído")]).toEqual([undefined, "done"]);
  expect(screen.getByText("Sem peças nesta etapa")).toBeDefined();
});

/** Auditoria de UI, item 42: a prévia tem o desenho do cartão do Kanban, só com o que o servidor manda. */
test("o cartão da prévia diz a OS, a peça, o produto e os disponíveis, como no Kanban", async () => {
  const card = (label: string, quantity: string, product = "Kit Vila") => ({
    order: "OS-0012",
    label,
    fields: [
      { label: "Quantidade", value: quantity },
      { label: "Produto", value: product },
      { label: "Responsável", value: "Ana" },
    ],
  });
  const lanes = [
    { name: "Corte", cards: [card("Árvore", "1200"), card("Casinha", "1"), card("Placa", "-2")] },
    { name: "Montagem", product: true, cards: [card("Kit Vila", "3")] },
    { name: "Concluído", cards: [card("Árvore", "40"), card("Placa", "1"), card("Kit Vila", "19")] },
  ];
  renderWithPlant(<UserAdministration />, {
    api: server((path) => (path.endsWith("/preview") ? { available: true, lanes } : directory)),
  });
  fireEvent.click(await screen.findByRole("button", { name: "Ver Kanban como Maria" }));
  const preview = await screen.findByRole("region", { name: "Kanban de Maria" });
  const lines = (await within(preview).findAllByRole("article")).map((ticket) =>
    [...ticket.children].map((line) => line.textContent),
  );
  expect(lines).toEqual([
    ["OS-0012", "Árvore", "Kit Vila", "1.200 para fazer"],
    ["OS-0012", "Casinha", "Kit Vila", "1 para fazer"],
    ["OS-0012", "Placa", "Kit Vila", "-2 para fazerApontado além do recebido. Confira."],
    // O cartão do produto não repete o nome dele.
    ["OS-0012", "Kit Vila", "3 para fazer"],
    ["OS-0012", "Árvore", "Kit Vila", "40 concluídas"],
    ["OS-0012", "Placa", "Kit Vila", "1 concluída"],
    ["OS-0012", "Kit Vila", "19 unidades concluídas"],
  ]);
  // Sem o andamento da etapa na resposta, nada de barra com número inventado.
  expect(within(preview).queryByRole("progressbar")).toBeNull();
});

test("seleciona outro usuário e reflete o perfil e o resumo fornecidos", async () => {
  const snapshot = {
    ...directory,
    teams: [],
    people: [
      { ...directory.people[0], teamIds: [] },
      { ...directory.people[0], id: "p2", name: "João", administrator: true, teamIds: [], effective: undefined },
    ],
  };
  renderWithPlant(<UserAdministration />, { api: server(() => snapshot) });
  fireEvent.click(await screen.findByRole("button", { name: /^João/ }));
  await screen.findByText("Resumo de acesso indisponível.");
  expect(screen.getByRole("heading", { name: "João" })).toBeDefined();
  fireEvent.click(screen.getByRole("button", { name: "Excluir usuário" }));
  keep();
  expect(screen.getByRole("heading", { name: "João" })).toBeDefined();
});

test("a primeira pessoa da lista não toma o lugar de uma escolhida antes de o efeito rodar", async () => {
  const setPerson = vi.fn();
  const admin = {
    personId: "",
    setPerson,
    open: vi.fn(),
    select: vi.fn(),
    arrival: { id: "", visit: 0 },
  } as unknown as Administration;
  const listed = directory as unknown as Directory;
  const read = { failed: false, retry: vi.fn() };
  renderWithPlant(<PeopleOverview directory={listed} admin={admin} person={read} version={0} />, { api: server() });
  await waitFor(() => expect(setPerson).toHaveBeenCalled());
  const [choose] = setPerson.mock.calls[0];
  expect(choose("p2")).toBe("p2");
  expect(choose("")).toBe("p1");
});

test("preserva a edição do usuário e orienta como conferir a gravação após um 503", async () => {
  const api = server((_path, method) => {
    if (method === "PUT") throw new ApiError(503);
    return directory;
  });
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  const name = screen.getByLabelText<HTMLInputElement>("Nome");
  fireEvent.change(name, { target: { value: "Maria Ferreira" } });
  fireEvent.click(screen.getByRole("button", { name: "Salvar alterações" }));
  const alert = await screen.findByRole("alert");
  expect(alert.textContent).toContain(
    "O servidor não confirmou a operação. Confira o cadastro antes de tentar novamente. Se o problema persistir, peça à administração para verificar o serviço de identidades.",
  );
  expect(name.value).toBe("Maria Ferreira");
  expect(within(alert).getByRole("button", { name: "Recarregar cadastros" })).toBeDefined();
});

test("a gravação que a trava de outra pessoa segurou diz isso, mantém o que foi marcado e passa ao salvar de novo", async () => {
  const busy = "Outra pessoa está gravando os mesmos dados; tente de novo.";
  let held = true;
  const api = server((_path, method) => {
    if (method === "PUT" && held) throw new ApiError(503, busy);
    return directory;
  });
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  const scope = screen.getByLabelText<HTMLSelectElement>("Aplicar aos registros de");
  fireEvent.change(scope, { target: { value: "s1" } });
  const costs = screen.getByLabelText<HTMLInputElement>("Kanban · Custos");
  expect(costs.checked).toBe(false);
  fireEvent.click(costs);
  const save = () => fireEvent.click(screen.getByRole("button", { name: "Salvar alterações" }));
  save();
  expect((await screen.findByRole("alert")).textContent).toBe(busy);
  expect([scope.value, costs.checked]).toEqual(["s1", true]);
  held = false;
  save();
  await screen.findByRole("button", { name: "Editar usuário" });
  const sent = api.mock.calls.filter(([, method]) => method === "PUT").map(([, , body]) => body);
  expect(sent).toHaveLength(2);
  expect(sent[1]).toEqual(sent[0]);
});

test.each([
  [403, "Acesso negado."],
  [404, "O cadastro não existe mais. Recarregue os cadastros para ver a lista atual."],
  [500, "O servidor não confirmou a operação. Confira os dados antes de reenviar."],
  [503, "O servidor não confirmou a operação. Confira os dados antes de reenviar."],
])("informa recusa %s sem atualizar os dados localmente", async (status, message) => {
  const api = server((_path, method) => {
    if (method === "DELETE") throw new ApiError(Number(status));
    return directory;
  });
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  fireEvent.click(screen.getByRole("button", { name: "Excluir equipe" }));
  confirmDeletion();
  await screen.findByText(message);
  fireEvent.click(screen.getByRole("button", { name: "Recarregar cadastros" }));
  await screen.findByRole("heading", { name: "Pintura das placas" });
});

test("vem marcado o que a equipe concede e Marcar todos alterna o módulo inteiro", async () => {
  const api = server();
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  fireEvent.change(screen.getByLabelText("Aplicar aos registros de"), { target: { value: "s1" } });
  const view = screen.getByLabelText<HTMLInputElement>("Kanban · Consultar");
  const costs = screen.getByLabelText<HTMLInputElement>("Kanban · Custos");
  expect([view.checked, costs.checked]).toEqual([true, false]);
  fireEvent.click(screen.getByLabelText("Marcar todos · Kanban"));
  expect([view.checked, costs.checked]).toEqual([true, true]);
  fireEvent.click(screen.getByLabelText("Desmarcar todos · Kanban"));
  expect([view.checked, costs.checked]).toEqual([false, false]);
  fireEvent.click(screen.getByRole("button", { name: "Salvar alterações" }));
  await waitFor(() =>
    expect(api.mock.calls.find(([, m]) => m === "PUT")?.[2]).toMatchObject({
      rules: [{ key: "board.open", sectorId: "s1", decision: "deny" }],
    }),
  );
});

test("o perfil escolhido já marca os acessos dele, e a ficha envia o perfil", async () => {
  const api = server();
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  fireEvent.change(screen.getByLabelText("Aplicar aos registros de"), { target: { value: "s1" } });
  const costs = screen.getByLabelText<HTMLInputElement>("Kanban · Custos");
  expect(costs.checked).toBe(false);
  fireEvent.change(screen.getByLabelText("Perfil"), { target: { value: "pr1" } });
  expect(screen.getByText("Vê as OS do setor e aponta o que produziu.")).toBeDefined();
  expect(costs.checked).toBe(true);
  expect(screen.getByText("Kanban · 2 de 2 marcadas")).toBeDefined();
  fireEvent.click(screen.getByRole("button", { name: "Salvar alterações" }));
  await waitFor(() =>
    expect(api.mock.calls.find(([, m]) => m === "PUT")?.[2]).toMatchObject({ profileId: "pr1", rules: [] }),
  );
});

/** Revalidação RAN01: o que a equipe e o perfil dão só no setor não vem marcado na unidade inteira, e marcar concede nela. */
test("na unidade inteira vem marcado só o que vale nela, e marcar grava a regra pessoal da unidade", async () => {
  const api = server();
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  fireEvent.change(screen.getByLabelText("Perfil"), { target: { value: "pr1" } });
  const view = screen.getByLabelText<HTMLInputElement>("Kanban · Consultar");
  const costs = screen.getByLabelText<HTMLInputElement>("Kanban · Custos");
  expect([view.checked, costs.checked]).toEqual([false, false]);
  expect(screen.getByText("Kanban · 0 de 2 marcadas")).toBeDefined();
  fireEvent.click(view);
  expect(view.checked).toBe(true);
  fireEvent.change(screen.getByLabelText("Aplicar aos registros de"), { target: { value: "s1" } });
  expect([view.checked, costs.checked]).toEqual([true, true]);
  fireEvent.click(screen.getByRole("button", { name: "Salvar alterações" }));
  await waitFor(() =>
    expect(api.mock.calls.find(([, m]) => m === "PUT")?.[2]).toMatchObject({
      rules: [{ key: "board.open", sectorId: null, decision: "allow" }],
    }),
  );
});

/** Revalidação R2AN03: num setor, o módulo que só abre na unidade inteira não aparece para marcar. */
test("num setor o módulo que só abre na unidade inteira não aparece marcado", async () => {
  const stock = {
    id: "stock",
    name: "Estoque",
    bySector: false,
    actions: [{ key: "stock.open", label: "Consultar", bySector: false, requires: [] }],
  };
  const profiles = [{ ...directory.profiles[0], rights: ["board.data.costs", "stock.open"] }];
  renderWithPlant(<UserAdministration />, {
    api: server(() => ({ ...directory, profiles, modules: [...directory.modules, { ...stock, fields: [] }] })),
  });
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  fireEvent.change(screen.getByLabelText("Perfil"), { target: { value: "pr1" } });
  expect(screen.getByText("Estoque · 0 de 1 marcadas")).toBeDefined();
  fireEvent.change(screen.getByLabelText("Aplicar aos registros de"), { target: { value: "s1" } });
  expect(screen.queryByText(/^Estoque ·/)).toBeNull();
  expect(screen.queryByLabelText("Estoque · Consultar")).toBeNull();
  expect(screen.getByText("Kanban · 2 de 2 marcadas")).toBeDefined();
  expect(screen.getByText(/os demais módulos valem só em todos os setores da unidade/)).toBeDefined();
});

/** Revalidação R3AN01: Criar OS só vale na unidade inteira; num setor a caixa não aparece. */
test("num setor a ação que só vale na unidade inteira não aparece", async () => {
  const orders = {
    id: "orders",
    name: "Ordens de produção",
    bySector: true,
    actions: [
      { key: "orders.open", label: "Consultar", bySector: true, requires: [] },
      { key: "orders.create", label: "Criar OS", bySector: false, requires: ["orders.open"] },
    ],
    fields: [],
  };
  renderWithPlant(<UserAdministration />, {
    api: server(() => ({ ...directory, modules: [...directory.modules, orders] })),
  });
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  expect(screen.getByLabelText("Ordens de produção · Criar OS")).toBeDefined();
  fireEvent.change(screen.getByLabelText("Aplicar aos registros de"), { target: { value: "s1" } });
  expect(screen.getByLabelText("Ordens de produção · Consultar")).toBeDefined();
  expect(screen.queryByLabelText("Ordens de produção · Criar OS")).toBeNull();
  expect(screen.getByText("Ordens de produção · 0 de 1 marcadas")).toBeDefined();
  expect(screen.getByText(/as ações que só valem na unidade inteira, como Criar OS/)).toBeDefined();
});

/** Revalidação RAN02: o setor que outra sessão cria chega a Permissões sem sair da tela e sem perder o rascunho. */
test("os setores da sessão mudam e Permissões relê o diretório mantendo o rascunho", async () => {
  let sectors = directory.sectors;
  const api = server(() => ({ ...directory, sectors }));
  const plant = { id: "eduk", name: "Fábrica", groupName: "Grupo", managed: false, accessRevision: "1", actions: [] };
  const screenWith = (list: Sector[]) => (
    <PlantSessionContext
      value={{ plant: { ...plant, sectors: list }, accountId: "a", api: api as ApiClient, navigate: vi.fn() }}
    >
      <UserAdministration />
    </PlantSessionContext>
  );
  const view = render(screenWith(sectors));
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  fireEvent.click(screen.getByRole("button", { name: "Criar equipe" }));
  fireEvent.change(screen.getByLabelText("Nome da equipe"), { target: { value: "Rascunho" } });
  const reads = api.mock.calls.length;
  view.rerender(screenWith(sectors));
  expect(api.mock.calls).toHaveLength(reads);
  sectors = [...sectors, { id: "s2", name: "Montagem", productionStep: true, parameters: [] }];
  view.rerender(screenWith(sectors));
  await screen.findByRole("option", { name: "Montagem" });
  expect(screen.getByLabelText<HTMLInputElement>("Nome da equipe").value).toBe("Rascunho");
});

test("cria e edita perfis com alcance, descrição e acessos", async () => {
  const api = server();
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("tab", { name: "Perfis" }));
  expect(screen.getByRole("heading", { name: "Produção" })).toBeDefined();
  fireEvent.click(screen.getByRole("button", { name: "Criar perfil" }));
  fireEvent.change(screen.getByLabelText("Nome do perfil"), { target: { value: "Vendas" } });
  fireEvent.change(screen.getByLabelText("Onde vale"), { target: { value: "unit" } });
  fireEvent.change(screen.getByLabelText("Descrição"), { target: { value: "Sem custos" } });
  fireEvent.click(screen.getByLabelText("Marcar todos · Kanban"));
  fireEvent.click(screen.getByLabelText("Kanban · Custos"));
  fireEvent.click(screen.getByRole("button", { name: "Salvar perfil" }));
  await waitFor(() => {
    const [path, , body] = checkNotNull(
      api.mock.calls.find(([, m]) => m === "POST"),
      "gravação do perfil",
    );
    expect(path).toBe("user-administration/profiles");
    expect(body).toMatchObject({ name: "Vendas", scope: "unit", description: "Sem custos", rights: ["board.open"] });
  });
  await screen.findByText("Alterações confirmadas.");
  fireEvent.click(await screen.findByRole("button", { name: "Editar perfil" }));
  expect(screen.getByLabelText<HTMLInputElement>("Nome do perfil").value).toBe("Produção");
  expect(screen.getByLabelText<HTMLInputElement>("Kanban · Custos").checked).toBe(true);
});

/** Dia na fábrica: catálogo com ação e módulo que só valem na unidade inteira. */
const wider = {
  ...directory,
  modules: [
    ...directory.modules,
    {
      id: "orders",
      name: "Ordens de produção",
      bySector: true,
      actions: [
        { key: "orders.open", label: "Consultar", bySector: true, requires: [] },
        { key: "orders.receive", label: "Conferir kits", bySector: false, requires: ["orders.open"] },
      ],
      fields: [],
    },
    {
      id: "planning",
      name: "Planejamento",
      bySector: false,
      actions: [{ key: "planning.open", label: "Consultar", bySector: false, requires: [] }],
      fields: [],
    },
  ],
};
const posted = (api: ReturnType<typeof server>) => api.mock.calls.filter(([, m]) => m === "POST" || m === "PUT");

/** Dia na fábrica, A1-09 e A1-11: o perfil por setor só oferece o que vale num setor e não grava sem acesso. */
test("o perfil por setor oferece só o que vale num setor e pede ao menos um acesso", async () => {
  const api = server(() => wider);
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("tab", { name: "Perfis" }));
  fireEvent.click(screen.getByRole("button", { name: "Criar perfil" }));
  fireEvent.change(screen.getByLabelText("Nome do perfil"), { target: { value: "Supervisor" } });
  fireEvent.change(screen.getByLabelText("Onde vale"), { target: { value: "unit" } });
  fireEvent.click(screen.getByLabelText("Ordens de produção · Conferir kits"));
  // Dia na fábrica, R1-02: a ação traz o Consultar do módulo.
  expect(screen.getByLabelText<HTMLInputElement>("Ordens de produção · Consultar").checked).toBe(true);
  expect(screen.getByLabelText("Planejamento · Consultar")).toBeDefined();
  fireEvent.change(screen.getByLabelText("Onde vale"), { target: { value: "sectors" } });
  expect(screen.queryByLabelText("Ordens de produção · Conferir kits")).toBeNull();
  expect(screen.queryByLabelText("Planejamento · Consultar")).toBeNull();
  expect(
    screen.getByText(/Criar, liberar, conferir, corrigir e encerrar OS pedem um perfil da unidade inteira/),
  ).toBeDefined();
  fireEvent.click(screen.getByLabelText("Ordens de produção · Consultar"));
  fireEvent.click(screen.getByRole("button", { name: "Salvar perfil" }));
  expect((await screen.findByRole("alert")).textContent).toBe("Marque ao menos um acesso.");
  expect(posted(api)).toEqual([]);
  fireEvent.click(screen.getByLabelText("Ordens de produção · Consultar"));
  expect(screen.queryByText("Marque ao menos um acesso.")).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Salvar perfil" }));
  await waitFor(() =>
    expect(posted(api)[0]?.[2]).toMatchObject({ name: "Supervisor", scope: "sectors", rights: ["orders.open"] }),
  );
});

/** Dia na fábrica, A1-12: o nome de perfil recusado fica marcado até mudar. */
test("o nome de perfil repetido fica marcado até mudar", async () => {
  const api = server((path, method) => {
    if (method === "POST") throw new ApiError(409, "Já existe um perfil com esse nome.");
    return directory;
  });
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("tab", { name: "Perfis" }));
  fireEvent.click(screen.getByRole("button", { name: "Criar perfil" }));
  const name = screen.getByLabelText<HTMLInputElement>("Nome do perfil");
  fireEvent.change(name, { target: { value: "Prodúção" } });
  fireEvent.click(screen.getByLabelText("Kanban · Consultar"));
  fireEvent.click(screen.getByRole("button", { name: "Salvar perfil" }));
  await waitFor(() => expect(name.getAttribute("aria-invalid")).toBe("true"));
  fireEvent.change(name, { target: { value: "Supervisão" } });
  expect(name.getAttribute("aria-invalid")).toBeNull();
});

/** Dia na fábrica, R1-02: no perfil e na equipe, a ação e o campo vêm com o Consultar do módulo e saem com ele. */
test.each([
  ["perfis", "Criar perfil"],
  ["equipes", "Criar equipe"],
])(
  "em %s, marcar uma ação ou um campo marca o Consultar do módulo, e desmarcar o Consultar tira as ações e os campos",
  async (name, open) => {
    const [kanban] = directory.modules;
    const report = { key: "board.report", label: "Apontar produção", bySector: true, requires: ["board.open"] };
    const api = server(() => ({ ...directory, modules: [{ ...kanban, actions: [...kanban.actions, report] }] }));
    renderWithPlant(<UserAdministration />, { api });
    fireEvent.click(await screen.findByRole("tab", { name: tabs[name] }));
    fireEvent.click(screen.getByRole("button", { name: open }));
    const box = (label: string) => screen.getByLabelText<HTMLInputElement>("Kanban · " + label);
    fireEvent.click(box("Custos"));
    expect(box("Consultar").checked).toBe(true);
    fireEvent.click(box("Consultar"));
    fireEvent.click(box("Apontar produção"));
    expect([box("Consultar").checked, box("Custos").checked]).toEqual([true, false]);
    fireEvent.click(box("Custos"));
    fireEvent.click(box("Consultar"));
    expect([box("Consultar").checked, box("Apontar produção").checked, box("Custos").checked]).toEqual([
      false,
      false,
      false,
    ]);
    await settled();
  },
);

/** Terceiro dia, T1-01: na ficha da pessoa, a ação vem com o Consultar do módulo no mesmo alcance e sai com ele. */
test("na ficha da pessoa, a ação marca o Consultar do módulo, e desmarcar o Consultar tira a ação", async () => {
  const api = server(() => wider);
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("button", { name: "Editar usuário" }));
  const box = (label: string) => screen.getByLabelText<HTMLInputElement>("Ordens de produção · " + label);
  const marked = () => [box("Consultar").checked, box("Conferir kits").checked];
  fireEvent.click(box("Conferir kits"));
  expect(marked()).toEqual([true, true]);
  fireEvent.click(box("Consultar"));
  expect(marked()).toEqual([false, false]);
  fireEvent.click(box("Conferir kits"));
  fireEvent.click(screen.getByRole("button", { name: "Salvar alterações" }));
  await waitFor(() =>
    expect(api.mock.calls.find(([, m]) => m === "PUT")?.[2]).toMatchObject({
      rules: [
        { key: "orders.open", sectorId: null, decision: "allow" },
        { key: "orders.receive", sectorId: null, decision: "allow" },
      ],
    }),
  );
  await settled();
});

/** Terceiro dia, T1-06: o Estoque do catálogo, onde lançar pede os campos do módulo na unidade inteira. */
const stockModule = {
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
  fields: [
    { key: "stock.data.costs", label: "Custos de produção e materiais", bySector: false, requires: ["stock.open"] },
    { key: "stock.data.people", label: "Nomes dos responsáveis", bySector: false, requires: ["stock.open"] },
  ],
};
const stockBoxes = ["Consultar", "Lançar estoque", "Custos de produção e materiais", "Nomes dos responsáveis"];

/** Terceiro dia, T1-06: a ficha nunca promete o que a tela não dá; o perfil marca junto o que a ação exige. */
test("no perfil da unidade inteira, Lançar estoque marca os campos que exige, e desmarcar um deles o tira", async () => {
  const api = server(() => ({ ...directory, modules: [...directory.modules, stockModule] }));
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("tab", { name: "Perfis" }));
  fireEvent.click(screen.getByRole("button", { name: "Criar perfil" }));
  fireEvent.change(screen.getByLabelText("Nome do perfil"), { target: { value: "Compras e estoque" } });
  fireEvent.change(screen.getByLabelText("Onde vale"), { target: { value: "unit" } });
  const box = (label: string) => screen.getByLabelText<HTMLInputElement>("Estoque · " + label);
  const marked = () => stockBoxes.map((label) => box(label).checked);
  fireEvent.click(box("Lançar estoque"));
  expect(marked()).toEqual([true, true, true, true]);
  fireEvent.click(box("Nomes dos responsáveis"));
  expect(marked()).toEqual([true, false, true, false]);
  fireEvent.click(box("Lançar estoque"));
  fireEvent.click(screen.getByRole("button", { name: "Salvar perfil" }));
  await waitFor(() =>
    expect(posted(api)[0]?.[2]).toMatchObject({
      rights: ["stock.open", "stock.data.costs", "stock.write", "stock.data.people"],
    }),
  );
});

/**
 * Terceiro dia, T1-02: a dica do perfil da unidade inteira usa os nomes das caixas, e marcar "Corrigir conferência" marca
 * as três que ela cita.
 */
test("a dica da unidade inteira cita as caixas que Corrigir conferência marca junto", async () => {
  const orders = {
    id: "orders",
    name: "Ordens de produção",
    bySector: true,
    actions: [
      { key: "orders.open", label: "Consultar", bySector: true, requires: [] },
      {
        key: "orders.correct",
        label: "Corrigir conferência",
        bySector: false,
        requires: ["orders.open", "orders.data.costs", "orders.data.people"],
      },
    ],
    fields: [
      { key: "orders.data.costs", label: "Custos de produção e materiais", bySector: true, requires: ["orders.open"] },
      { key: "orders.data.people", label: "Nomes dos responsáveis", bySector: true, requires: ["orders.open"] },
    ],
  };
  renderWithPlant(<UserAdministration />, { api: server(() => ({ ...directory, modules: [orders] })) });
  fireEvent.click(await screen.findByRole("tab", { name: "Perfis" }));
  fireEvent.click(screen.getByRole("button", { name: "Criar perfil" }));
  fireEvent.change(screen.getByLabelText("Onde vale"), { target: { value: "unit" } });
  expect(
    screen.getByText(
      "Corrigir conferência e as divergências abertas pedem, na unidade inteira, Consultar, Custos de produção e " +
        "materiais e Nomes dos responsáveis de Ordens de produção: marcar Corrigir conferência marca as três.",
    ),
  ).toBeDefined();
  fireEvent.click(screen.getByLabelText("Ordens de produção · Corrigir conferência"));
  const cited = ["Consultar", "Custos de produção e materiais", "Nomes dos responsáveis"];
  expect(
    cited.map((label) => screen.getByLabelText<HTMLInputElement>("Ordens de produção · " + label).checked),
  ).toEqual([true, true, true]);
  await settled();
});

/** Dia na fábrica, A1-09: a equipe vale no setor dela e só oferece o que vale num setor. */
test("a equipe oferece só os acessos que valem num setor", async () => {
  const api = server(() => wider);
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  fireEvent.click(screen.getByRole("button", { name: "Editar equipe" }));
  expect(screen.getByLabelText("Ordens de produção · Consultar")).toBeDefined();
  expect(screen.queryByLabelText("Ordens de produção · Conferir kits")).toBeNull();
  expect(screen.queryByLabelText("Planejamento · Consultar")).toBeNull();
  await settled();
});

/** Os parágrafos da confirmação de exclusão aberta. */
const confirmationText = (heading: string) =>
  [
    ...checkNotNull(screen.getByRole("heading", { name: heading }).parentElement, "confirmação").querySelectorAll("p"),
  ].map((p) => p.textContent);

/** Dia na fábrica, R1-12: sem ninguém, a exclusão só diz isso; com gente, diz quantos no número certo. */
test("excluir perfil ou equipe diz quem perde os acessos no número certo, e sem ninguém só diz isso", async () => {
  const empty = { ...directory.teams[0], memberIds: [], memberNames: [] };
  const crowded = {
    ...directory.teams[0],
    id: "t2",
    name: "Corte",
    memberIds: ["p1", "p2"],
    memberNames: ["Maria", "Ana"],
  };
  const profiles = [directory.profiles[0], { ...directory.profiles[0], id: "pr2", name: "Turno", members: 2 }];
  renderWithPlant(<UserAdministration />, { api: server(() => ({ ...directory, teams: [empty, crowded], profiles })) });
  fireEvent.click(await screen.findByRole("tab", { name: "Perfis" }));
  fireEvent.click(screen.getAllByRole("button", { name: "Excluir perfil" })[0]);
  expect(confirmationText("Excluir Produção?")).toEqual(["Ninguém usa este perfil."]);
  keep();
  fireEvent.click(screen.getAllByRole("button", { name: "Editar perfil" })[1]);
  expect(screen.getByText("2 pessoas usam este perfil; as mudanças valem para todas.")).toBeDefined();
  fireEvent.click(screen.getByRole("button", { name: "Cancelar" }));
  fireEvent.click(screen.getAllByRole("button", { name: "Excluir perfil" })[1]);
  expect(confirmationText("Excluir Turno?")).toEqual([
    "2 pessoas usam este perfil e perderão os acessos dele. Suas contas e seus registros serão preservados.",
  ]);
  keep();
  fireEvent.click(screen.getByRole("tab", { name: "Pessoas" }));
  fireEvent.click(screen.getByRole("tab", { name: "Equipes e setores" }));
  fireEvent.click(screen.getAllByRole("button", { name: "Excluir equipe" })[0]);
  expect(confirmationText("Excluir Pintura das placas?")).toEqual(["Ninguém está nesta equipe."]);
  keep();
  fireEvent.click(screen.getAllByRole("button", { name: "Excluir equipe" })[1]);
  expect(confirmationText("Excluir Corte?")).toEqual([
    "2 integrantes perderão os acessos concedidos por esta equipe. Suas contas e seus registros serão preservados.",
  ]);
  await settled();
});

test("edita um perfil em uso avisando quantos o usam e o exclui pela revisão", async () => {
  const profiles = [{ ...directory.profiles[0], members: 1 }];
  const api = server(() => ({ ...directory, profiles }));
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("tab", { name: "Perfis" }));
  expect(screen.getByText("1 pessoa")).toBeDefined();
  fireEvent.click(screen.getByRole("button", { name: "Editar perfil" }));
  expect(screen.getByText("1 pessoa usa este perfil; as mudanças valem para ela.")).toBeDefined();
  fireEvent.click(screen.getByRole("button", { name: "Salvar perfil" }));
  await screen.findByText("Alterações confirmadas.");
  expect(api.mock.calls.find(([, m]) => m === "PUT")?.slice(0, 3)).toEqual([
    "user-administration/profiles/pr1",
    "PUT",
    expect.objectContaining({ name: "Produção", revision: 1 }),
  ]);
  fireEvent.click(await screen.findByRole("button", { name: "Excluir perfil" }));
  // Dia na fábrica, A1-18: a confirmação diz quantos perdem os acessos.
  expect(confirmationText("Excluir Produção?")).toEqual([
    "1 pessoa usa este perfil e perderá os acessos dele. Sua conta e seus registros serão preservados.",
  ]);
  confirmDeletion();
  await waitFor(() =>
    expect(api.mock.calls.find(([, m]) => m === "DELETE")).toEqual([
      "user-administration/profiles/pr1?revision=1",
      "DELETE",
    ]),
  );
});

test("cadastra e exclui setores na tela de equipes e mostra o perfil de cada integrante", async () => {
  const sectors = [
    { id: "s1", name: "Pintura", productionStep: true, parameters: [] },
    { id: "s2", name: "Corte", productionStep: true, parameters: [] },
  ];
  const api = server(() => ({ ...directory, sectors }));
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  expect(screen.getByText("Em uso em 1 equipe")).toBeDefined();
  expect(screen.queryByRole("button", { name: "Excluir setor Pintura" })).toBeNull();
  fireEvent.change(screen.getByLabelText("Novo setor"), { target: { value: " Montagem " } });
  fireEvent.click(screen.getByRole("button", { name: "Cadastrar setor" }));
  await screen.findByText("Alterações confirmadas.");
  expect(api.mock.calls.find(([, m]) => m === "POST")?.slice(0, 3)).toEqual([
    "user-administration/sectors",
    "POST",
    expect.objectContaining({ name: "Montagem", productionStep: true }),
  ]);
  await screen.findByRole("heading", { name: "Equipes da unidade" });
  fireEvent.change(screen.getByLabelText("Novo setor"), { target: { value: "Financeiro" } });
  fireEvent.click(screen.getByRole("checkbox", { name: "É etapa da produção" }));
  fireEvent.click(screen.getByRole("button", { name: "Cadastrar setor" }));
  await waitFor(() =>
    expect(api.mock.calls.filter(([, m]) => m === "POST").at(-1)?.[2]).toEqual(
      expect.objectContaining({ name: "Financeiro", productionStep: false }),
    ),
  );
  await screen.findByRole("heading", { name: "Equipes da unidade" });
  expect((screen.getByRole("checkbox", { name: "É etapa da produção" }) as HTMLInputElement).checked).toBe(true);
  fireEvent.click(screen.getByRole("checkbox", { name: "Corte é etapa da produção" }));
  inDialog(/^Tirar das etapas$/);
  await waitFor(() =>
    expect(api.mock.calls.find(([, m]) => m === "PUT")).toEqual([
      "user-administration/sectors/s2",
      "PUT",
      { productionStep: false },
    ]),
  );
  await screen.findByRole("heading", { name: "Equipes da unidade" });
  fireEvent.click(screen.getByRole("button", { name: "Excluir setor Corte" }));
  confirmDeletion();
  await waitFor(() =>
    expect(api.mock.calls.find(([, m]) => m === "DELETE")).toEqual(["user-administration/sectors/s2", "DELETE"]),
  );
  fireEvent.click(await screen.findByRole("button", { name: "Editar equipe" }));
  expect(await screen.findByText("Sem perfil", { selector: ".ua-member small" })).toBeDefined();
});

/**
 * Varredura V18: o setor recusado mantém o nome digitado e o motivo do servidor; o reenvio leva a mesma chave, que só
 * devolve o setor gravado por ela, e o cadastro confirmado troca a chave.
 */
test("o setor recusado fica no campo e o reenvio leva a mesma chave", async () => {
  let refuse = true;
  const api = server((path, method) => {
    if (method === "POST" && refuse) throw new ApiError(409, "Já existe um setor com esse nome.");
    return path === "user-administration/sectors" && method === "POST" ? directory.sectors[0] : directory;
  });
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  fireEvent.change(screen.getByLabelText("Novo setor"), { target: { value: "Pintura" } });
  fireEvent.click(screen.getByRole("button", { name: "Cadastrar setor" }));
  expect(await screen.findByText("Já existe um setor com esse nome.")).toBeDefined();
  expect((screen.getByLabelText("Novo setor") as HTMLInputElement).value).toBe("Pintura");
  refuse = false;
  fireEvent.change(screen.getByLabelText("Novo setor"), { target: { value: "Montagem" } });
  fireEvent.click(screen.getByRole("button", { name: "Cadastrar setor" }));
  await screen.findByText("Alterações confirmadas.");
  fireEvent.change(screen.getByLabelText("Novo setor"), { target: { value: "Solda" } });
  fireEvent.click(screen.getByRole("button", { name: "Cadastrar setor" }));
  await waitFor(() => expect(api.mock.calls.filter(([, m]) => m === "POST")).toHaveLength(3));
  const keys = api.mock.calls.filter(([, m]) => m === "POST").map(([, , body]) => (body as { id: string }).id);
  expect(keys[0]).toMatch(/^[0-9a-f-]{36}$/);
  expect(keys[1]).toBe(keys[0]);
  expect(keys[2]).not.toBe(keys[0]);
});

/**
 * Revalidação R3AN03: durante o envio do setor novo o campo fica travado, e o nome digitado não se perde na resposta.
 * Terceiro dia, T1-17: o botão diz "Cadastrando…" (`aria-busy`) enquanto o pedido dele não volta.
 */
test("o campo do setor novo fica travado enquanto o cadastro não responde", async () => {
  let answer: (value: unknown) => void = () => {};
  const api = server((path, method) => (method === "POST" ? new Promise((resolve) => (answer = resolve)) : directory));
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  fireEvent.change(screen.getByLabelText("Novo setor"), { target: { value: "Montagem" } });
  fireEvent.click(screen.getByRole("button", { name: "Cadastrar setor" }));
  await waitFor(() => expect((screen.getByLabelText("Novo setor") as HTMLInputElement).disabled).toBe(true));
  const sending = screen.getByRole<HTMLButtonElement>("button", { name: "Cadastrando…" });
  expect([sending.disabled, sending.getAttribute("aria-busy")]).toEqual([true, "true"]);
  answer(directory.sectors[0]);
  await screen.findByText("Alterações confirmadas.");
  expect((screen.getByLabelText("Novo setor") as HTMLInputElement).disabled).toBe(false);
  expect(screen.getByRole("button", { name: "Cadastrar setor" }).getAttribute("aria-busy")).toBeNull();
});

/** Revalidação R3AN02: o nome recusado por duplicado fica marcado, e a recusa sai quando o nome muda. */
test("o nome de setor ou de equipe recusado fica marcado até mudar", async () => {
  const api = server((path, method) => {
    if (method === "POST" && path.endsWith("sectors")) throw new ApiError(409, "Já existe um setor com esse nome.");
    if (method === "PUT") throw new ApiError(409, "Já existe uma equipe com esse nome nesse setor");
    return directory;
  });
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  const sector = screen.getByLabelText("Novo setor");
  fireEvent.change(sector, { target: { value: "Pintura" } });
  fireEvent.click(screen.getByRole("button", { name: "Cadastrar setor" }));
  await screen.findByText("Já existe um setor com esse nome.");
  expect(sector.getAttribute("aria-invalid")).toBe("true");
  fireEvent.change(sector, { target: { value: "Pintura 2" } });
  expect(sector.getAttribute("aria-invalid")).toBeNull();
  expect(screen.queryByText("Já existe um setor com esse nome.")).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Editar equipe" }));
  await screen.findByLabelText("Maria");
  fireEvent.click(screen.getByRole("button", { name: "Salvar equipe" }));
  await screen.findByText("Já existe uma equipe com esse nome nesse setor");
  const team = screen.getByLabelText("Nome da equipe");
  expect(team.getAttribute("aria-invalid")).toBe("true");
  fireEvent.change(team, { target: { value: "Outra equipe" } });
  expect(team.getAttribute("aria-invalid")).toBeNull();
  expect(screen.queryByText("Já existe uma equipe com esse nome nesse setor")).toBeNull();
  expect(screen.queryByRole("button", { name: "Recarregar cadastros" })).toBeNull();
});

/** Dia na fábrica A1-01 e A1-02: o nome vazio, só de espaços ou longo demais é recusado na tela, sem cortar nem enviar. */
test("o setor sem nome ou com nome acima de 128 caracteres é recusado na tela, com o campo marcado", async () => {
  const api = server();
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  const sector = screen.getByLabelText<HTMLInputElement>("Novo setor");
  const create = screen.getByRole("button", { name: "Cadastrar setor" });
  fireEvent.click(create);
  expect(screen.getByRole("alert").textContent).toBe("Informe o nome do setor.");
  expect(document.activeElement).toBe(sector);
  expect(sector.getAttribute("aria-invalid")).toBe("true");
  fireEvent.change(sector, { target: { value: "   " } });
  expect(sector.getAttribute("aria-invalid")).toBeNull();
  expect(screen.queryByRole("alert")).toBeNull();
  fireEvent.click(create);
  expect(screen.getByRole("alert").textContent).toBe("Informe o nome do setor.");
  const long = "Montagem dos kits pedagógicos ".repeat(5);
  fireEvent.change(sector, { target: { value: long } });
  expect(sector.value).toBe(long);
  expect(sector.getAttribute("aria-invalid")).toBe("true");
  expect(screen.getByRole("alert").textContent).toBe("Use até 128 caracteres no nome do setor (tem 149).");
  fireEvent.click(create);
  expect(api.mock.calls.some(([, m]) => m === "POST")).toBe(false);
  fireEvent.change(sector, { target: { value: long.slice(0, 128) } });
  expect(screen.queryByRole("alert")).toBeNull();
  fireEvent.click(create);
  await waitFor(() =>
    expect(api.mock.calls.find(([, m]) => m === "POST")?.[2]).toMatchObject({ name: long.slice(0, 128).trim() }),
  );
});

/** Dia na fábrica, R1-01: o nome da equipe e o do perfil têm o tratamento do setor: inteiros, marcados e sem envio. */
test.each([
  ["equipes", "Editar equipe", "Nome da equipe", "Salvar equipe", "da equipe"],
  ["perfis", "Criar perfil", "Nome do perfil", "Salvar perfil", "do perfil"],
])(
  "o nome longo demais em %s fica inteiro no campo, marcado, e não é enviado",
  async (screenName, open, label, save, of) => {
    const api = server();
    renderWithPlant(<UserAdministration />, { api });
    fireEvent.click(await screen.findByRole("tab", { name: tabs[screenName] }));
    fireEvent.click(screen.getByRole("button", { name: open }));
    if (screenName === "perfis") fireEvent.click(screen.getByLabelText("Kanban · Consultar"));
    const long =
      "Equipe de acabamento fino e controle de qualidade das pecas cortadas a laser antes da pintura e da montagem " +
      "final dos kits pedagogicos";
    const name = screen.getByLabelText<HTMLInputElement>(label);
    fireEvent.change(name, { target: { value: long } });
    expect(name.value).toBe(long);
    expect(name.getAttribute("aria-invalid")).toBe("true");
    expect(screen.getByRole("alert").textContent).toBe(`Use até 128 caracteres no nome ${of} (tem 134).`);
    fireEvent.click(screen.getByRole("button", { name: save }));
    expect(posted(api)).toEqual([]);
    fireEvent.change(name, { target: { value: long.slice(0, 128) } });
    expect(name.getAttribute("aria-invalid")).toBeNull();
    expect(screen.queryByRole("alert")).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: save }));
    await waitFor(() => expect(posted(api)[0]?.[2]).toMatchObject({ name: long.slice(0, 128) }));
  },
);

/**
 * Terceiro dia, T1-03: o nome em branco ou só com espaços é recusado pela tela, com a frase do sistema e o campo marcado,
 * como o do setor; nada da bolha do navegador ("Corresponda ao formato solicitado").
 */
test.each([
  ["em branco", "equipes", "Editar equipe", "Nome da equipe", "Salvar equipe", "da equipe", ""],
  ["só com espaços", "equipes", "Editar equipe", "Nome da equipe", "Salvar equipe", "da equipe", "    "],
  ["em branco", "perfis", "Criar perfil", "Nome do perfil", "Salvar perfil", "do perfil", ""],
  ["só com espaços", "perfis", "Criar perfil", "Nome do perfil", "Salvar perfil", "do perfil", "    "],
])(
  "o nome %s em %s é recusado pela tela, com a frase e o campo marcado",
  async (_blank, screenName, open, label, save, of, typed) => {
    const api = server();
    renderWithPlant(<UserAdministration />, { api });
    fireEvent.click(await screen.findByRole("tab", { name: tabs[screenName] }));
    fireEvent.click(screen.getByRole("button", { name: open }));
    if (screenName === "perfis") fireEvent.click(screen.getByLabelText("Kanban · Consultar"));
    const name = screen.getByLabelText<HTMLInputElement>(label);
    fireEvent.change(name, { target: { value: typed } });
    expect(screen.queryByRole("alert")).toBeNull();
    fireEvent.click(screen.getByRole("button", { name: save }));
    expect(screen.getByRole("alert").textContent).toBe(`Informe o nome ${of}.`);
    await waitFor(() => expect(document.activeElement).toBe(name));
    expect(name.getAttribute("aria-invalid")).toBe("true");
    expect(name.validity.valid).toBe(true);
    expect(posted(api)).toEqual([]);
    fireEvent.change(name, { target: { value: "Acabamento" } });
    expect(screen.queryByRole("alert")).toBeNull();
    expect(name.getAttribute("aria-invalid")).toBeNull();
  },
);

/**
 * Terceiro dia, Q1-01: o nome do parâmetro do setor em branco, só com espaços ou acima de 80 caracteres é recusado pela
 * tela, com a frase do sistema e o campo marcado; nada da bolha do navegador, nada enviado, e a faixa de cima não diz que
 * as alterações foram confirmadas.
 */
test.each([
  ["em branco", ""],
  ["só com espaços", "   "],
])("o nome do parâmetro %s é recusado pela tela, com a frase e o campo marcado", async (_blank, typed) => {
  const sectors = [{ id: "s1", name: "Pintura", productionStep: true, parameters: [{ kind: "info", name: "Cor" }] }];
  const api = server(() => ({ ...directory, sectors }));
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  fireEvent.click(screen.getByRole("button", { name: "Parâmetros de Pintura" }));
  const form = screen.getByRole("form", { name: "Parâmetros de Pintura" });
  const save = () => fireEvent.click(within(form).getByRole("button", { name: "Salvar parâmetros" }));
  // Uma gravação que deu certo deixa a faixa "Alterações confirmadas."; a recusa seguinte da tela a tira.
  save();
  await screen.findByText("Alterações confirmadas.");
  fireEvent.click(within(form).getByRole("button", { name: "Incluir parâmetro" }));
  const name = within(form).getByLabelText<HTMLInputElement>("Nome do parâmetro 2");
  fireEvent.change(name, { target: { value: typed } });
  const puts = () => api.mock.calls.filter(([, m]) => m === "PUT").length;
  const before = puts();
  save();
  expect(within(form).getByRole("alert").textContent).toBe("Informe o nome do parâmetro 2.");
  expect(document.activeElement).toBe(name);
  expect(name.getAttribute("aria-invalid")).toBe("true");
  expect(name.validity.valid).toBe(true);
  expect(puts()).toBe(before);
  expect(screen.queryByText("Alterações confirmadas.")).toBeNull();
  fireEvent.change(name, { target: { value: "Tinta" } });
  expect(within(form).queryByRole("alert")).toBeNull();
  expect(name.getAttribute("aria-invalid")).toBeNull();
});

test("o nome do parâmetro acima de 80 caracteres fica inteiro no campo e é recusado", async () => {
  const sectors = [{ id: "s1", name: "Pintura", productionStep: true, parameters: [] }];
  const api = server(() => ({ ...directory, sectors }));
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  fireEvent.click(screen.getByRole("button", { name: "Parâmetros de Pintura" }));
  const form = screen.getByRole("form", { name: "Parâmetros de Pintura" });
  fireEvent.click(within(form).getByRole("button", { name: "Incluir parâmetro" }));
  const name = within(form).getByLabelText<HTMLInputElement>("Nome do parâmetro 1");
  const long = "x".repeat(81);
  fireEvent.change(name, { target: { value: long } });
  expect(name.value).toBe(long);
  expect(name.getAttribute("aria-invalid")).toBe("true");
  expect(within(form).getByRole("alert").textContent).toBe("Use até 80 caracteres no nome do parâmetro 1 (tem 81).");
  fireEvent.click(within(form).getByRole("button", { name: "Salvar parâmetros" }));
  expect(api.mock.calls.some(([, m]) => m === "PUT")).toBe(false);
  fireEvent.change(name, { target: { value: long.slice(0, 80) } });
  expect(within(form).queryByRole("alert")).toBeNull();
  await settled();
});

/** Terceiro dia, Q1-02: a equipe sem setor é recusada pela tela, com a frase e o campo marcado, não pela bolha do navegador. */
test("a equipe sem setor é recusada pela tela, e a recusa sai quando o campo é preenchido", async () => {
  const api = server();
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  fireEvent.click(screen.getByRole("button", { name: "Criar equipe" }));
  const name = screen.getByLabelText<HTMLInputElement>("Nome da equipe");
  const sector = screen.getByLabelText<HTMLSelectElement>("Setor");
  const alerts = () => screen.queryAllByRole("alert").map((alert) => alert.textContent);
  expect(alerts()).toEqual([]);
  fireEvent.click(screen.getByRole("button", { name: "Salvar equipe" }));
  expect(alerts()).toEqual(["Informe o nome da equipe.", "Escolha o setor da equipe."]);
  expect([name, sector].map((field) => field.getAttribute("aria-invalid"))).toEqual(["true", "true"]);
  expect(sector.validity.valid).toBe(true);
  expect(posted(api)).toEqual([]);
  fireEvent.change(name, { target: { value: "Pintura 2" } });
  fireEvent.click(screen.getByRole("button", { name: "Salvar equipe" }));
  expect(alerts()).toEqual(["Escolha o setor da equipe."]);
  expect(posted(api)).toEqual([]);
  fireEvent.change(sector, { target: { value: "s1" } });
  expect(alerts()).toEqual([]);
  expect(sector.getAttribute("aria-invalid")).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Salvar equipe" }));
  await waitFor(() => expect(posted(api)[0]?.[2]).toMatchObject({ name: "Pintura 2", sectorId: "s1" }));
});

/** Dia na fábrica A1-03 e A1-04: excluir o setor e tirá-lo das etapas (ou devolvê-lo) pedem confirmação com o efeito. */
test("excluir o setor e mudar a marca de etapa da produção só gravam depois de confirmar", async () => {
  const sectors = [
    { id: "emb", name: "Embalagem", productionStep: true, parameters: [] },
    { id: "adm", name: "Escritório", productionStep: false, parameters: [] },
  ];
  const api = server(() => ({ ...directory, sectors }));
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  const step = screen.getByRole<HTMLInputElement>("checkbox", { name: "Embalagem é etapa da produção" });
  fireEvent.click(step);
  let dialog = screen.getByRole("dialog", { name: "Tirar Embalagem das etapas da produção?" });
  expect(dialog.textContent).toContain(
    "Embalagem deixa de aparecer no Setor das etapas do roteiro da Engenharia. Os parâmetros dele ficam guardados",
  );
  expect(step.checked).toBe(true);
  fireEvent.click(within(dialog).getByRole("button", { name: "Manter como etapa" }));
  expect(screen.queryByRole("dialog")).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Excluir setor Embalagem" }));
  dialog = screen.getByRole("dialog", { name: "Excluir o setor Embalagem?" });
  expect(dialog.textContent).toContain("Na Engenharia, a etapa que usa este setor passa a aparecer fora da lista.");
  fireEvent.click(within(dialog).getByRole("button", { name: "Manter setor" }));
  expect(api.mock.calls.some(([, m]) => m === "PUT" || m === "DELETE")).toBe(false);
  fireEvent.click(screen.getByRole("checkbox", { name: "Escritório é etapa da produção" }));
  dialog = screen.getByRole("dialog", { name: "Voltar Escritório às etapas da produção?" });
  expect(dialog.textContent).toContain("Escritório volta ao Setor das etapas do roteiro da Engenharia");
  fireEvent.click(within(dialog).getByRole("button", { name: "Voltar às etapas" }));
  await waitFor(() =>
    expect(api.mock.calls.find(([, m]) => m === "PUT")).toEqual([
      "user-administration/sectors/adm",
      "PUT",
      { productionStep: true },
    ]),
  );
});

test("o setor alterado por outra pessoa avisa, mantém os parâmetros digitados e leva a revisão da tela", async () => {
  const conflict = "Este cadastro mudou enquanto você editava. Recarregue para ver a versão atual.";
  const sectors = [{ id: "s1", name: "Pintura", productionStep: true, parameters: [], revision: 3 }];
  const api = server((_, method) => {
    if (method === "PUT") throw new ApiError(409, conflict);
    return { ...directory, sectors };
  });
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  fireEvent.click(screen.getByRole("button", { name: "Parâmetros de Pintura" }));
  const form = screen.getByRole("form", { name: "Parâmetros de Pintura" });
  fireEvent.click(within(form).getByRole("button", { name: "Incluir parâmetro" }));
  fireEvent.change(within(form).getByLabelText("Nome do parâmetro 1"), { target: { value: "Cor" } });
  fireEvent.click(within(form).getByRole("button", { name: "Salvar parâmetros" }));
  expect(await screen.findByText(conflict)).toBeDefined();
  expect(screen.getByRole("button", { name: "Recarregar cadastros" })).toBeDefined();
  expect((within(form).getByLabelText("Nome do parâmetro 1") as HTMLInputElement).value).toBe("Cor");
  fireEvent.click(screen.getByRole("checkbox", { name: "Pintura é etapa da produção" }));
  inDialog(/^Tirar das etapas$/);
  await waitFor(() =>
    expect(api.mock.calls.filter(([, m]) => m === "PUT").map(([, , body]) => body)).toEqual([
      { parameters: [{ kind: "info", name: "Cor" }], revision: 3 },
      { productionStep: false, revision: 3 },
    ]),
  );
});

/** O setor Pintura com um parâmetro só, na revisão dada. */
const painting = (revision: number, name: string) => [
  { id: "s1", name: "Pintura", productionStep: true, parameters: [{ kind: "info", name }], revision },
];

test("a releitura do setor troca os parâmetros só enquanto ninguém os mudou, e a edição leva a revisão de quando começou", async () => {
  const conflict = "Este cadastro mudou enquanto você editava. Recarregue para ver a versão atual.";
  let sectors = painting(3, "Cor");
  let refuse = true;
  const api = server((_, method) => {
    if (method === "PUT" && refuse) throw new ApiError(409, conflict);
    return { ...directory, sectors };
  });
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  fireEvent.click(screen.getByRole("button", { name: "Parâmetros de Pintura" }));
  const form = screen.getByRole("form", { name: "Parâmetros de Pintura" });
  const name = () => within(form).getByLabelText<HTMLInputElement>("Nome do parâmetro 1");
  const save = () => fireEvent.click(within(form).getByRole("button", { name: "Salvar parâmetros" }));
  /** Outra pessoa muda o setor, e um cadastro nesta tela relê a lista. */
  const reread = async (next: typeof sectors) => {
    sectors = next;
    const reads = () => api.mock.calls.filter(([path]) => path === "user-administration").length;
    const before = reads();
    fireEvent.change(screen.getByLabelText("Novo setor"), { target: { value: "Solda" } });
    fireEvent.click(screen.getByRole("button", { name: "Cadastrar setor" }));
    await waitFor(() => expect(reads()).toBe(before + 1));
    await settled();
  };
  await reread(painting(4, "Tinta"));
  expect(name().value).toBe("Tinta");
  fireEvent.change(name(), { target: { value: "Verniz" } });
  await reread(painting(5, "Demãos"));
  expect(name().value).toBe("Verniz");
  save();
  expect(await screen.findByText(conflict)).toBeDefined();
  expect(name().value).toBe("Verniz");
  // Gravada a edição, a releitura volta a valer.
  refuse = false;
  sectors = painting(6, "Verniz fosco");
  save();
  await waitFor(() => expect(name().value).toBe("Verniz fosco"));
  const sent = { parameters: [{ kind: "info", name: "Verniz" }], revision: 4 };
  expect(api.mock.calls.filter(([, m]) => m === "PUT").map(([, , body]) => body)).toEqual([sent, sent]);
});

test.each([
  ["a releitura chega depois da confirmação", null, painting(4, "Tinta"), 4],
  ["a releitura chega antes da confirmação", painting(4, "Tinta"), painting(4, "Tinta"), 4],
  ["outra pessoa grava no meio", painting(5, "Demãos"), painting(5, "Demãos"), 3],
  ["outra pessoa volta à lista de antes", painting(5, "Cor"), painting(5, "Cor"), 3],
])("o parâmetro digitado durante o envio fica na tela: %s", async (_case, before, after, revision) => {
  let sectors = painting(3, "Cor");
  let confirm: (saved?: unknown) => void = () => undefined;
  const api = server((_, method) =>
    method === "PUT"
      ? new Promise((resolve) => {
          confirm = resolve;
        })
      : { ...directory, sectors },
  );
  const plant = { id: "eduk", name: "Fábrica", groupName: "Grupo", managed: false, accessRevision: "1", actions: [] };
  const screenWith = (list: Sector[]) => (
    <PlantSessionContext
      value={{ plant: { ...plant, sectors: list }, accountId: "a", api: api as ApiClient, navigate: vi.fn() }}
    >
      <UserAdministration />
    </PlantSessionContext>
  );
  const view = render(screenWith([]));
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  fireEvent.click(screen.getByRole("button", { name: "Parâmetros de Pintura" }));
  const form = screen.getByRole("form", { name: "Parâmetros de Pintura" });
  const name = () => within(form).getByLabelText<HTMLInputElement>("Nome do parâmetro 1");
  const save = () => fireEvent.click(within(form).getByRole("button", { name: "Salvar parâmetros" }));
  const reads = () => api.mock.calls.filter(([path]) => path === "user-administration").length;
  fireEvent.change(name(), { target: { value: "Tinta" } });
  save();
  fireEvent.change(name(), { target: { value: "Verniz" } });
  if (before) {
    sectors = before;
    view.rerender(screenWith(directory.sectors));
    await waitFor(() => expect(reads()).toBe(2));
    await settled();
  }
  sectors = after;
  const last = reads();
  await act(async () => confirm());
  await waitFor(() => expect(reads()).toBe(last + 1));
  await settled();
  expect(name().value).toBe("Verniz");
  save();
  const sent = (parameter: string, over: number) => ({
    parameters: [{ kind: "info", name: parameter }],
    revision: over,
  });
  expect(api.mock.calls.filter(([, m]) => m === "PUT").map(([, , body]) => body)).toEqual([
    sent("Tinta", 3),
    sent("Verniz", revision),
  ]);
  await act(async () => confirm());
});

test("depois de salvar os parâmetros, a linha incluída abre sem recusa", async () => {
  const api = server(() => ({ ...directory, sectors: painting(3, "Cor") }));
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  fireEvent.click(screen.getByRole("button", { name: "Parâmetros de Pintura" }));
  const form = screen.getByRole("form", { name: "Parâmetros de Pintura" });
  fireEvent.click(within(form).getByRole("button", { name: "Salvar parâmetros" }));
  await screen.findByText("Alterações confirmadas.");
  await settled();
  fireEvent.click(within(form).getByRole("button", { name: "Incluir parâmetro" }));
  expect(within(form).getByLabelText("Nome do parâmetro 2").getAttribute("aria-invalid")).toBeNull();
  expect(within(form).queryByRole("alert")).toBeNull();
});

test("o setor cadastra os parâmetros do cartão da etapa", async () => {
  const sectors = [
    { id: "s1", name: "Pintura", productionStep: true, parameters: [{ kind: "info", name: "Cor" }] },
    { id: "adm", name: "Escritório", productionStep: false, parameters: [] },
  ];
  const api = server(() => ({ ...directory, sectors }));
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  expect(screen.queryByRole("button", { name: "Parâmetros de Escritório" })).toBeNull();
  const toggle = screen.getByRole("button", { name: "Parâmetros de Pintura" });
  expect(toggle.textContent).toContain("Parâmetros (1)");
  fireEvent.click(toggle);
  fireEvent.click(toggle);
  expect(screen.queryByRole("form", { name: "Parâmetros de Pintura" })).toBeNull();
  fireEvent.click(toggle);
  const form = screen.getByRole("form", { name: "Parâmetros de Pintura" });
  // A lista esvaziada recebe o parâmetro de novo pelo mesmo botão.
  fireEvent.click(within(form).getByRole("button", { name: "Remover parâmetro 1" }));
  fireEvent.click(within(form).getByRole("button", { name: "Incluir parâmetro" }));
  fireEvent.change(within(form).getByLabelText("Nome do parâmetro 1"), { target: { value: "Cor" } });
  expect(within(form).queryByRole("checkbox")).toBeNull();
  const include = within(form).getByRole("button", { name: "Incluir parâmetro" });
  for (const [kind, name] of [
    ["material", " Tinta "],
    ["number", "Demãos"],
    ["time", "CÓR"],
  ]) {
    fireEvent.click(include);
    const row = within(form).getAllByRole("combobox").length;
    fireEvent.change(within(form).getByLabelText(`Tipo do parâmetro ${row}`), { target: { value: kind } });
    fireEvent.change(within(form).getByLabelText(`Nome do parâmetro ${row}`), { target: { value: name } });
  }
  fireEvent.click(within(form).getByRole("button", { name: "Salvar parâmetros" }));
  const repeated = "Use nomes diferentes, sem repetir o mesmo nome em maiúsculas ou sem acento.";
  expect(within(form).getAllByText(repeated)).toHaveLength(2);
  expect(api.mock.calls.some(([, m]) => m === "PUT")).toBe(false);
  fireEvent.click(within(form).getByRole("button", { name: "Remover parâmetro 4" }));
  fireEvent.click(within(form).getByRole("button", { name: "Salvar parâmetros" }));
  await waitFor(() =>
    expect(api.mock.calls.find(([, m]) => m === "PUT")).toEqual([
      "user-administration/sectors/s1",
      "PUT",
      {
        parameters: [
          { kind: "info", name: "Cor" },
          { kind: "material", name: "Tinta" },
          { kind: "number", name: "Demãos" },
        ],
      },
    ]),
  );
});

/** Dia na fábrica A1-05: os nomes repetidos ficam marcados, e a recusa sai quando o nome muda ou a linha sai. */
test("o parâmetro repetido marca os campos e a recusa some quando o nome muda ou a linha sai", async () => {
  const parameters = [
    { kind: "time", name: "Tempo (min por peça)" },
    { kind: "material", name: "Tinta" },
  ];
  const sectors = [{ id: "s1", name: "Pintura", productionStep: true, parameters }];
  const api = server(() => ({ ...directory, sectors }));
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  fireEvent.click(screen.getByRole("button", { name: "Parâmetros de Pintura" }));
  const form = screen.getByRole("form", { name: "Parâmetros de Pintura" });
  fireEvent.click(within(form).getByRole("button", { name: "Incluir parâmetro" }));
  const name = (row: number) => within(form).getByLabelText(`Nome do parâmetro ${row}`);
  const refused = () =>
    [1, 2, 3].map(
      (row) => document.getElementById(name(row).getAttribute("aria-describedby") ?? "")?.textContent ?? "",
    );
  fireEvent.change(name(3), { target: { value: "TEMPO (MIN POR PECA)" } });
  fireEvent.click(within(form).getByRole("button", { name: "Salvar parâmetros" }));
  const repeated = "Use nomes diferentes, sem repetir o mesmo nome em maiúsculas ou sem acento.";
  // A recusa fica sob cada um dos dois, e o foco vai ao primeiro.
  expect(refused()).toEqual([repeated, "", repeated]);
  expect(document.activeElement).toBe(name(1));
  expect([1, 2, 3].map((row) => name(row).getAttribute("aria-invalid"))).toEqual(["true", null, "true"]);
  fireEvent.change(name(3), { target: { value: "Demãos" } });
  expect(within(form).queryByRole("alert")).toBeNull();
  expect([1, 2, 3].map((row) => name(row).getAttribute("aria-invalid"))).toEqual([null, null, null]);
  fireEvent.change(name(3), { target: { value: "tinta" } });
  expect(refused()).toEqual(["", repeated, repeated]);
  expect(name(2).getAttribute("aria-invalid")).toBe("true");
  fireEvent.click(within(form).getByRole("button", { name: "Remover parâmetro 3" }));
  expect(within(form).queryByRole("alert")).toBeNull();
  expect(name(2).getAttribute("aria-invalid")).toBeNull();
  expect(api.mock.calls.some(([, m]) => m === "PUT")).toBe(false);
  await settled();
});

/** Dia na fábrica A1-06: a contagem é a dos parâmetros do setor, e sem parâmetro não há títulos sobre a lista vazia. */
test("o botão conta os parâmetros do setor, e o setor sem nenhum não mostra os títulos da lista", async () => {
  const fields = ["Tempo de corte", "Peças por placa", "Placa", "Espessura (mm)"];
  const parameters = fields.map((name) => ({ kind: "number", name }));
  const sectors = [
    { id: "laser", name: "Corte a Laser", productionStep: true, parameters },
    { id: "s1", name: "Pintura", productionStep: true, parameters: [] },
  ];
  const api = server(() => ({ ...directory, sectors }));
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  const toggle = (name: string) => screen.getByRole("button", { name: `Parâmetros de ${name}` });
  expect(toggle("Corte a Laser").textContent).toBe("Parâmetros (4) ▾");
  expect(toggle("Pintura").textContent).toBe("Parâmetros (0) ▾");
  fireEvent.click(toggle("Pintura"));
  const pintura = screen.getByRole("form", { name: "Parâmetros de Pintura" });
  expect(within(pintura).queryByText("Tipo")).toBeNull();
  expect(within(pintura).queryByText("Nome do parâmetro")).toBeNull();
  fireEvent.click(within(pintura).getByRole("button", { name: "Incluir parâmetro" }));
  expect(within(pintura).getByText("Nome do parâmetro")).toBeDefined();
  await settled();
});

test("sem setores, a tela de equipes orienta a cadastrar o setor primeiro", async () => {
  const api = server(() => ({ ...directory, teams: [], sectors: [] }));
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  expect(screen.getByText("Nenhum setor cadastrado. Cadastre o setor antes de criar a equipe.")).toBeDefined();
  fireEvent.click(screen.getByRole("button", { name: "Criar equipe" }));
  expect(screen.getByText("Cadastre o setor na aba Equipes e setores.")).toBeDefined();
  await settled();
});

test("o histórico de acessos mostra quem fez o quê, soma negativas e pagina para trás", async () => {
  const entry = {
    id: 90,
    at: "2026-12-03T12:00:00Z",
    actorName: "Administrador",
    action: "admin.grant",
    target: "eduk/p1",
    result: "allowed",
    reason: "Administração do ERP",
    ip: "203.0.113.7",
    occurrences: 1,
    lastAt: null,
  };
  const denied = {
    ...entry,
    id: 89,
    actorName: null,
    action: "stock.post",
    result: "denied",
    occurrences: 12,
    lastAt: "2026-12-03T12:00:40Z",
    ip: null,
  };
  const login = { ...denied, id: 88, action: "context.read", occurrences: 1, lastAt: null };
  const catalog = { ...denied, id: 87, action: "board.open", occurrences: 1, lastAt: null };
  // Varredura V12: o alvo e o motivo mostram nomes, e não ids.
  const person = "1433ce95-2b48-43dd-849f-b083b9b135ef";
  const renamed = { ...entry, id: 86, action: "access.profile", target: `eduk/${person}`, reason: "- → pr1", ip: null };
  const api = server((path) => {
    if (path === "user-administration/history")
      return { entries: [entry, denied, login, catalog, renamed], next: 89, names: { [person]: "Bia" } };
    if (path === "user-administration/history?before=89")
      return { entries: [{ ...entry, id: 10, action: "custom.key" }], next: null, names: {} };
    return directory;
  });
  renderWithPlant(<UserAdministration />, { api, plantId: "eduk" });
  fireEvent.click(await screen.findByRole("tab", { name: "Histórico" }));
  expect(await screen.findByText("Tornou administrador")).toBeTruthy();
  expect(screen.getByText("Negado (12 vezes)")).toBeTruthy();
  expect(screen.getByText("Tentou entrar no ERP")).toBeTruthy();
  expect(screen.getByText("Kanban · Consultar")).toBeTruthy();
  expect(screen.getAllByText("Conta desconhecida")).toHaveLength(3);
  expect(screen.getByText("IP 203.0.113.7")).toBeTruthy();
  expect(screen.getByText("Bia")).toBeTruthy();
  expect(screen.getByText("sem perfil → Produção")).toBeTruthy();
  expect(screen.queryByText(person)).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Mais antigos" }));
  expect(await screen.findByText("custom.key")).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Mais antigos" })).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Mais recentes" }));
  expect(await screen.findByText("Tornou administrador")).toBeTruthy();
  fireEvent.click(screen.getByRole("tab", { name: "Pessoas" }));
  expect(await screen.findByText("Pessoas e acessos")).toBeTruthy();
});

test("o histórico indisponível oferece nova tentativa", async () => {
  let fail = true;
  const api = server((path) => {
    if (path.startsWith("user-administration/history")) {
      if (fail) throw new ApiError(503);
      return { entries: [], next: null };
    }
    return directory;
  });
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("tab", { name: "Histórico" }));
  expect(await screen.findByText("Não foi possível carregar o histórico de acessos.")).toBeTruthy();
  fail = false;
  fireEvent.click(screen.getByRole("button", { name: "Tentar novamente" }));
  expect(await screen.findByText("Nenhum registro.")).toBeTruthy();
});

test("a busca de pessoas vai ao servidor e avisa quando a lista falha", async () => {
  const api = server((path) => {
    if (path.includes("?q=")) throw Error();
    return directory;
  });
  renderWithPlant(<UserAdministration />, { api: api });
  fireEvent.change(await screen.findByLabelText("Buscar pessoa"), { target: { value: "  Ana Paula " } });
  await screen.findByText("Não foi possível carregar a lista de pessoas.");
  expect(api.mock.calls.map(([path]) => path)).toContain("user-administration/people?q=Ana%20Paula");
});

test("a lista de pessoas, em ordem de nome, pagina por Próximos e Anteriores", async () => {
  const joao = { ...directory.people[0], id: "p2", name: "João" };
  const api = vi.fn(async (path: string) => {
    if (path === "user-administration/people") return { items: [directory.people[0]], next: "c1" };
    if (path === "user-administration/people?after=c1") return { items: [joao], next: null };
    if (path.startsWith("user-administration/people/")) return path.endsWith("p2") ? joao : directory.people[0];
    return directory;
  });
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("button", { name: "Próximos" }));
  await screen.findByRole("button", { name: /João/ });
  expect(screen.queryByRole("button", { name: "Mais antigos" })).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Anteriores" }));
  await screen.findByRole("button", { name: "Próximos" });
});

test("o setor ainda usado por regra pessoal ou função não sai, e a tela diz por quê", async () => {
  const sectors = [...directory.sectors, { id: "s2", name: "Corte", productionStep: true, parameters: [] }];
  const api = server((_path, method) => {
    if (method === "DELETE") throw new ApiError(409);
    return { ...directory, sectors };
  });
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  fireEvent.click(screen.getByRole("button", { name: "Excluir setor Corte" }));
  confirmDeletion();
  expect((await screen.findByRole("alert")).textContent).toContain(
    "Setor em uso: ainda há regra pessoal ou função ligada a ele.",
  );
});

/** Auditoria de UI, item 39: as quatro seções são abas da mesma tela, e a aba aberta é a que rotula o painel. */
test("as abas de Permissões levam a cada cadastro e continuam à vista", async () => {
  const history = { entries: [], next: null, names: {} };
  renderWithPlant(<UserAdministration />, { api: server((path) => (path.endsWith("/history") ? history : directory)) });
  const opened = async (name: string, title: string) => {
    fireEvent.click(await screen.findByRole("tab", { name }));
    expect(await screen.findByRole("heading", { name: title })).toBeDefined();
    expect(screen.getByRole("tab", { selected: true }).textContent).toBe(name);
    expect(screen.getByRole("tabpanel", { name })).toBeDefined();
  };
  await opened("Perfis", "Perfis de acesso");
  await opened("Equipes e setores", "Equipes da unidade");
  await opened("Histórico", "Histórico de acessos");
  await opened("Pessoas", "Pessoas e acessos");
  expect(screen.getAllByRole("tab").map((tab) => tab.textContent)).toEqual([
    "Pessoas",
    "Perfis",
    "Equipes e setores",
    "Histórico",
  ]);
});

/** Auditoria de UI, item 41: o histórico filtra por pessoa e período no servidor e recomeça da primeira página. */
test("o histórico filtra por pessoa e período, e o período ao contrário não vai ao servidor", async () => {
  const api = server((path) =>
    path.startsWith("user-administration/history") ? { entries: [], next: null, names: {} } : directory,
  );
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("tab", { name: "Histórico" }));
  await screen.findByRole("option", { name: "Maria" });
  fireEvent.change(screen.getByLabelText("Pessoa"), { target: { value: "p1" } });
  fireEvent.change(screen.getByLabelText("Início do período"), { target: { value: "2026-12-10" } });
  const asked = () => api.mock.calls.map(([path]) => String(path)).filter((path) => path.includes("/history"));
  await waitFor(() => expect(asked().at(-1)).toBe("user-administration/history?person=p1&from=2026-12-10"));
  const before = asked().length;
  fireEvent.change(screen.getByLabelText("Fim do período"), { target: { value: "2026-12-09" } });
  expect(screen.getByRole("alert").textContent).toBe("O início do período é depois do fim.");
  expect(asked()).toHaveLength(before);
  fireEvent.change(screen.getByLabelText("Fim do período"), { target: { value: "2026-12-12" } });
  await waitFor(() =>
    expect(asked().at(-1)).toBe("user-administration/history?person=p1&from=2026-12-10&until=2026-12-12"),
  );
  fireEvent.change(screen.getByLabelText("Pessoa"), { target: { value: "" } });
  await waitFor(() => expect(asked().at(-1)).toBe("user-administration/history?from=2026-12-10&until=2026-12-12"));
});

test("a lista de pessoas do filtro que falha oferece nova tentativa sem esconder o histórico", async () => {
  const api = server((path) => {
    if (path === "user-administration/people") throw Error();
    return path.startsWith("user-administration/history") ? { entries: [], next: null, names: {} } : directory;
  });
  renderWithPlant(<UserAdministration />, { api });
  fireEvent.click(await screen.findByRole("tab", { name: "Histórico" }));
  expect(await screen.findByText("Não foi possível carregar a lista de pessoas.")).toBeDefined();
  expect(await screen.findByText("Nenhum registro.")).toBeDefined();
});

/** Auditoria de UI, item 40: o setor em uso diz por quê e não oferece um Excluir que o servidor recusaria. */
test("o setor em uso diz quem o usa no lugar de Excluir", async () => {
  const sector = (id: string, name: string, usage: object) => ({
    ...{ id, name, usage },
    productionStep: true,
    parameters: [],
  });
  const sectors = [
    sector("s1", "Pintura", { teams: 2, people: 1, links: 0 }),
    sector("s2", "Corte", { teams: 0, people: 2, links: 1 }),
    sector("s3", "Montagem", { teams: 0, people: 0, links: 0 }),
  ];
  renderWithPlant(<UserAdministration />, { api: server(() => ({ ...directory, sectors })) });
  fireEvent.click(await screen.findByRole("tab", { name: "Equipes e setores" }));
  expect(screen.getByText("Em uso em 2 equipes, 1 acesso ajustado")).toBeDefined();
  expect(screen.getByText("Em uso em 2 acessos ajustados, 1 vínculo antigo")).toBeDefined();
  expect(screen.getAllByRole("button", { name: /^Excluir setor/ }).map((b) => b.getAttribute("aria-label"))).toEqual([
    "Excluir setor Montagem",
  ]);
  await settled();
});

/** Auditoria de UI, item 38: no celular a ficha e o cartão ficam longe do toque; o foco leva até eles. */
test("escolher a pessoa leva à ficha, e cancelar a edição volta ao cadastro de onde se saiu", async () => {
  const people = [directory.people[0], { ...directory.people[0], id: "p2", name: "João" }];
  renderWithPlant(<UserAdministration />, { api: server(() => ({ ...directory, people })) });
  fireEvent.click(await screen.findByRole("button", { name: /^João/ }));
  await waitFor(() => expect(document.activeElement).toBe(screen.getByRole("heading", { name: "João" })));
  fireEvent.click(screen.getByRole("button", { name: "Editar usuário" }));
  fireEvent.click(screen.getByRole("button", { name: "Cancelar" }));
  await waitFor(() => expect(document.activeElement).toBe(screen.getByRole("heading", { name: "João" })));
  fireEvent.click(screen.getByRole("tab", { name: "Equipes e setores" }));
  fireEvent.click(screen.getByRole("button", { name: "Editar equipe" }));
  fireEvent.click(await screen.findByRole("button", { name: "Cancelar" }));
  expect(document.activeElement).toBe(screen.getByRole("heading", { name: "Pintura das placas" }));
  fireEvent.click(screen.getByRole("button", { name: "Criar equipe" }));
  fireEvent.click(await screen.findByRole("button", { name: "Cancelar" }));
  expect(document.activeElement).toBe(screen.getByRole("button", { name: "Criar equipe" }));
});
