import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import React from "react";
import { afterEach, expect, test, vi } from "vitest";
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { AppShell as Workspace } from "../packages/app/src/AppShell";
import { allowedRoute, visibleMenu } from "../packages/app/src/menu";
import { ApiError } from "../packages/shared/src/api/http";
import { checkNotNull } from "./support/checkNotNull";
import { pickSheet } from "./support/pickSheet";
import { settled } from "./support/settled";
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
});
const button = (name: string) => screen.getByRole("button", { name });
const click = async (name: string) => {
  await act(async () => {
    fireEvent.click(button(name));
  });
};
const field = (name: string, value: string) =>
  fireEvent.change(screen.getByLabelText(name, { exact: true }), {
    target: { value },
  });
const plant = {
  id: "eduk",
  name: "Fábrica",
  groupName: "Mundo Eduk",
  actions: ["engineering.edit", "engineering.read", "engineering.publish", "account.suspend"],
  sectors: [{ id: "corte", name: "Corte", productionStep: true }],
  accessRevision: "1",
};
const defaultContext = { accountId: "teste", units: [plant] };
const useFetch = (handler: (p: string, m: string | undefined, v: any) => unknown) =>
  vi.stubGlobal(
    "fetch",
    vi.fn(async (path: string, init: RequestInit) => {
      const result =
        path === "/api/me/context"
          ? defaultContext
          : await handler(
              path.replace(/^\/api\/units\/[^/]+\//, ""),
              init.method,
              init.body ? JSON.parse(String(init.body)) : undefined,
            );
      return result instanceof Response ? result : new Response(JSON.stringify(result));
    }),
  );
test("estação de turno identifica o portal e o módulo em uso", async () => {
  useFetch(() => []);
  render(<Workspace token={async () => "jwt"} logout={() => {}} />);
  const banner = within(screen.getByRole("banner"));
  expect(banner.getByText("ERP Fábrica")).toBeTruthy();
  expect(banner.getByText("Estação de turno")).toBeTruthy();
  const menu = within(await screen.findByRole("navigation", { name: "Menu principal" }));
  // Sem página no endereço, abre a primeira tela liberada, e não a Equipe; nada diz que faltou acesso.
  expect(menu.getByRole("button", { name: "Engenharia", current: "page" })).toBeTruthy();
  expect(screen.getByRole("heading", { name: "Engenharia", level: 1 })).toBeTruthy();
  expect(screen.queryByText(/Você não tem acesso/)).toBeNull();
  await waitFor(() => expect(document.title).toBe("Engenharia · ERP Fábrica"));
  expect(screen.getByRole("button", { name: "Menu · Engenharia", expanded: false })).toBeTruthy();
  await click("Menu · Engenharia");
  fireEvent.keyDown(document.body, { key: "Escape" });
  const toggle = screen.getByRole("button", { name: "Menu · Engenharia", expanded: false });
  expect(document.activeElement).toBe(toggle);
  await click("Menu · Engenharia");
  await click("Pessoas do setor");
  expect(menu.getByRole("button", { name: "Pessoas do setor", current: "page" })).toBeTruthy();
  expect(screen.getByRole("button", { name: "Menu · Pessoas do setor", expanded: false })).toBeTruthy();
  expect(document.title).toBe("Pessoas do setor · ERP Fábrica");
  fireEvent.click(screen.getByRole("link", { name: "Pular para o conteúdo" }));
  expect(document.activeElement).toBe(screen.getByRole("main"));
});
/** Dia na fábrica A1-16: a tela proibida aberta pelo endereço troca o endereço pelo da tela aberta, sem entrada nova. */
test("a tela proibida aberta pelo endereço troca o endereço pelo da tela que abriu", async () => {
  window.history.replaceState(null, "", "/?page=sales&saleId=v1");
  const entries = window.history.length;
  useFetch(() => []);
  render(<Workspace token={async () => "jwt"} logout={() => {}} />);
  const menu = within(await screen.findByRole("navigation", { name: "Menu principal" }));
  expect(await menu.findByRole("button", { name: "Engenharia", current: "page" })).toBeTruthy();
  await waitFor(() => expect(window.location.search).toBe("?page=engineering"));
  expect(window.history).toHaveLength(entries);
  expect(screen.getByText("Você não tem acesso a Vendas. Peça ao administrador.")).toBeTruthy();
  await click("Pessoas do setor");
  expect(screen.queryByText(/Você não tem acesso/)).toBeNull();
  expect(window.location.search).toBe("?page=team");
  expect(window.history).toHaveLength(entries + 1);
  await settled();
});
test("UI-A1 carregamento, equipe, lista vazia, erro e saída", async () => {
  const logout = vi.fn(),
    token = vi.fn(async () => "jwt");
  let finish!: (rows: unknown[]) => void;
  const pendingTeam = new Promise<unknown[]>((resolve) => {
    finish = resolve;
  });
  window.history.replaceState(null, "", "/?page=team");
  useFetch(() => pendingTeam);
  render(<Workspace token={token} logout={logout} />);
  await screen.findByText("Carregando pessoas…");
  expect(screen.queryByRole("alert")).toBeNull();
  expect(screen.queryByRole("button", { name: "Acessos" })).toBeNull();
  await act(async () =>
    finish([
      { id: "1", name: "Ana", role: "Líder de equipe" },
      { id: "2", name: "João Otávio Silva", role: null },
      { id: "3", name: "Antonio da Silva", role: "Operador" },
    ]),
  );
  await screen.findByText("Ana");
  for (const label of ["A", "JO", "AS", "Líder de equipe", "Função não informada", "3 pessoas"])
    expect(screen.getByText(label)).toBeTruthy();
  expect(screen.queryByLabelText("Trocar unidade")).toBeNull();
  useFetch(() => []);
  await act(async () => {
    window.dispatchEvent(new Event("focus"));
  });
  expect(screen.getByText("Nenhuma pessoa nos setores")).toBeTruthy();
  useFetch(() => new Response("{}", { status: 500 }));
  await act(async () => {
    window.dispatchEvent(new Event("focus"));
  });
  expect(screen.getByRole("alert").textContent).toContain("Não foi possível carregar as pessoas do setor.");
  useFetch(() => []);
  await click("Tentar novamente");
  expect(screen.getByText("Nenhuma pessoa nos setores")).toBeTruthy();
  await click("Sair");
  expect(logout).toHaveBeenCalled();
  await settled();
});
test("seleção de unidade, setores e revogação", async () => {
  localStorage.clear();
  const u = {
    ...plant,
    actions: ["team.read"],
    sectors: [
      { id: "corte", name: "Corte" },
      { id: "pintura", name: "Pintura" },
    ],
  };
  const otherUnit = { ...u, id: "outra", name: "Outra", groupName: "Grupo regional" };
  let units = [u, otherUnit];
  vi.stubGlobal(
    "fetch",
    vi.fn(async (p: string) =>
      p.endsWith("context")
        ? new Response(JSON.stringify({ accountId: "duas", units }))
        : units.length
          ? new Response(
              p.includes("pintura")
                ? '[{"id":"2","name":"Bruno","role":null}]'
                : '[{"id":"1","name":"Ana","role":null}]',
            )
          : new Response("", { status: 403 }),
    ),
  );
  render(<Workspace token={async () => "jwt"} logout={() => {}} />);
  // A primeira escolha é um botão por unidade.
  fireEvent.click(await screen.findByRole("button", { name: u.name }));
  const groupAtSignOut = () =>
    within(checkNotNull(button("Sair").parentElement, "grupo do botão Sair")).getByRole("definition").textContent;
  expect(groupAtSignOut()).toBe(u.groupName);
  field("Trocar unidade", otherUnit.id);
  expect(groupAtSignOut()).toBe(otherUnit.groupName);
  await screen.findByText("Bruno");
  expect(screen.getByText("Ana")).toBeTruthy();
  expect(screen.getByRole("row", { name: /Ana.*Corte$/ })).toBeTruthy();
  expect(screen.getByRole("row", { name: /Bruno.*Pintura$/ })).toBeTruthy();
  field("Setor", "corte");
  await screen.findByText("Ana");
  expect(screen.queryByText("Bruno")).toBeNull();
  units = [];
  await act(async () => {
    window.dispatchEvent(new Event("focus"));
  });
  await screen.findByText("Nenhuma unidade liberada");
  expect(screen.getByRole("button", { name: "Entrar com outra conta" })).toBeTruthy();
  expect(screen.queryByText("Ana")).toBeNull();
  await settled();
});
test("entrada indisponível e conta suspensa", async () => {
  const token = vi.fn(async () => "jwt");
  token.mockRejectedValueOnce(new ApiError(401));
  const app = render(<Workspace token={token} logout={() => {}} />);
  expect(await screen.findByText("Entre novamente.")).toBeTruthy();
  app.unmount();
  vi.stubGlobal(
    "fetch",
    vi.fn(async () => new Response("", { status: 403 })),
  );
  render(<Workspace token={token} logout={() => {}} />);
  expect(await screen.findByText("Acesso negado.")).toBeTruthy();
  await settled();
});
test("UI-E2 cadastros, rascunho e histórico consultável", { timeout: 15_000 }, async () => {
  const kinds = ["category", "unit", "material", "product", "part"];
  const rows: any = Object.fromEntries(
    kinds.map((k) => [
      k,
      [
        {
          kind: k,
          id: k,
          value: {
            name: k,
            code: k,
            dimension: "",
            active: true,
            unitId: k === "material" ? "unit" : undefined,
          },
        },
      ],
    ]),
  );
  rows.product.push({
    ...rows.product[0],
    id: "second-product",
    value: { ...rows.product[0].value, code: "KIT2", name: "Segundo kit" },
  });
  const drafts = new Map<string, unknown>();
  const published = new Map<string, unknown>();
  useFetch((path, method, body) => {
    const bits = path.split("/");
    if (bits[0] === "catalog") return method === "GET" ? rows[bits[1]] : { id: bits[1], kind: bits[1], value: body };
    if (bits[0] === "route-steps")
      return [
        { id: "corte", name: "Corte" },
        { id: "pintura", name: "Pintura" },
      ];
    if (bits[0] !== "products") return [];
    const productId = bits[1];
    if (path.endsWith("publication")) {
      published.set(productId, drafts.get(productId));
      return 1;
    }
    if (path.endsWith("/draft")) return { draft: null };
    if (path.endsWith("/preview")) return { materials: [], stageMinutes: {}, pending: [] };
    if (path.endsWith("versions")) return published.has(productId) ? [1] : [];
    if (path.endsWith("versions/1"))
      return {
        product: rows.product.find((p: { id: string }) => p.id === productId),
        version: 1,
        sheet: published.get(productId),
        parts: rows.part,
        materials: [{ material: rows.material[0], unit: rows.unit[0] }],
      };
    drafts.set(productId, body.sheet || body);
    return { id: "draft", revision: 1 };
  });
  render(<Workspace token={async () => "jwt"} logout={() => {}} />);
  await waitFor(() => expect(screen.getByRole("button", { name: "Cadastros" }).matches(":disabled")).toBe(false));
  await click("Cadastros");
  field("Tipo", "category");
  await click("category · category");
  expect(screen.getByText(/Editando category · category/)).toBeTruthy();
  field("Descrição", "Madeira");
  await click("Salvar alterações");
  field("Tipo", "unit");
  field("Código", "kg");
  field("Descrição", "Quilo");
  field("Dimensão", "massa");
  fireEvent.click(screen.getByLabelText("Ativo"));
  await click("Salvar cadastro");
  field("Tipo", "material");
  field("Código", "m");
  field("Descrição", "md");
  field("Família do material", "category");
  field("Unidade de referência", "unit");
  await click("Salvar cadastro");
  field("Filtrar itens cadastrados", "sem resultados");
  expect(screen.queryByText("material · material")).toBeNull();
  await click("Cancelar cadastro");
  await pickSheet("Produto", "product · product");
  await click("Remover peça");
  await click("Adicionar item");
  field("Peça do produto", "part");
  await click("part · part");
  await click("Cadastrar peça");
  await click("Cancelar cadastro");
  const line = (name: string) => within(screen.getByRole("group", { name }));
  const perKit = (name: string, value?: string) => {
    const input = line(name).getByLabelText<HTMLInputElement>("Quantidade por unidade");
    if (value !== undefined) fireEvent.change(input, { target: { value } });
    return input.value;
  };
  perKit("Peça 1", "2");
  // A peça nova segue a ficha publicada dela: sem roteiro nem corte na linha.
  expect(line("Peça 1").queryByLabelText("Nova etapa")).toBeNull();
  await click("Adicionar item");
  fireEvent.change(checkNotNull(screen.getAllByLabelText("Tipo de item").at(-1), "último tipo de item"), {
    target: { value: "material" },
  });
  await click("Remover item direto");
  await click("Adicionar item");
  fireEvent.change(checkNotNull(screen.getAllByLabelText("Tipo de item").at(-1), "último tipo de item"), {
    target: { value: "material" },
  });
  field("Item direto", "ausente");
  expect(screen.getByText("Nenhum item encontrado")).toBeTruthy();
  field("Item direto", "material");
  await click("material · material");
  await click("Cadastrar matéria-prima");
  await click("Cancelar cadastro");
  perKit("Item direto 1", "0.5");
  await click("Salvar rascunho");
  perKit("Peça 1", "3");
  perKit("Peça 1", "2");
  await click("Salvar rascunho");
  await click("Publicar ficha");
  await click("Consultar V1");
  expect(screen.getByRole("heading", { name: "product · V1" })).toBeTruthy();
  await click("Editar composição");
  expect(perKit("Peça 1")).toBe("2");
  expect(perKit("Item direto 1")).toBe("0,5");
  field("Item direto", "");
  await pickSheet("Produto", "KIT2 · Segundo kit");
  field("Peça do produto", "part");
  await click("part · part");
  perKit("Peça 1", "4");
  await click("Publicar ficha");
  expect(screen.getByRole("heading", { name: "Segundo kit · V1" })).toBeTruthy();
  await pickSheet("Produto", "product · product");
  expect(screen.getByRole("heading", { name: "product · V1" })).toBeTruthy();
  await click("Editar composição");
  expect(perKit("Peça 1")).toBe("2");
  await pickSheet("Produto", "KIT2 · Segundo kit");
  await click("Editar composição");
  expect(perKit("Peça 1")).toBe("4");
  await click("Novo produto");
  field("Código", "P2");
  field("Descrição", "Kit novo");
  await click("Salvar cadastro");
  expect(screen.getByLabelText("Peça do produto")).toBeTruthy();
  await settled();
});
/** Um dado inesperado numa tela não leva junto o menu nem o "Sair". */
test("a tela que falha ao desenhar mostra o aviso, mantém o menu e o Sair, e trocar de tela recomeça", async () => {
  vi.spyOn(console, "error").mockImplementation(() => {});
  window.history.replaceState(null, "", "/?page=team");
  // Uma pessoa sem nome não existe no contrato: a lista quebra ao desenhar.
  let people: unknown[] = [{ id: "1", role: null }];
  useFetch(() => people);
  render(<Workspace token={async () => "jwt"} logout={() => {}} />);
  expect(await screen.findByText("Não foi possível abrir a tela. Confira a rede e tente de novo.")).toBeTruthy();
  expect(button("Sair")).toBeTruthy();
  people = [];
  await click("Engenharia");
  expect(await screen.findByRole("heading", { name: "Engenharia", level: 1 })).toBeTruthy();
  expect(screen.queryByText(/Não foi possível abrir a tela/)).toBeNull();
  await click("Pessoas do setor");
  expect(await screen.findByText("Nenhuma pessoa nos setores")).toBeTruthy();
  await settled();
});
test("inicialização OIDC, renovação e saída", async () => {
  const init = vi.fn().mockResolvedValue(true),
    updateToken = vi.fn(),
    logout = vi.fn();
  vi.doMock("keycloak-js", () => ({
    default: class {
      init = init;
      updateToken = updateToken;
      logout = logout;
      token = "ok";
    },
  }));
  document.body.innerHTML = '<div id="root"></div>';
  useFetch(() => []);
  window.history.replaceState(null, "", "/?page=team");
  vi.resetModules();
  await act(async () => {
    await import("../packages/app/src/main");
  });
  await screen.findByText("Nenhuma pessoa nos setores");
  await click("Sair");
  expect(updateToken).toHaveBeenCalledWith(15);
  expect(logout).toHaveBeenCalled();
  await settled();
});
/** Uma versão nova no ar com a aba antiga aberta: o arquivo do módulo já não existe, e a tela não pode ficar em branco. */
test("o módulo que não baixa oferece nova tentativa", async () => {
  vi.resetModules();
  vi.doMock("../packages/engineering/src", () => {
    throw new Error("Failed to fetch dynamically imported module");
  });
  const { AppShell } = await import("../packages/app/src/AppShell");
  useFetch(() => []);
  render(<AppShell token={async () => "jwt"} logout={() => {}} />);
  expect(await screen.findByText("Não foi possível abrir a tela. Confira a rede e tente de novo.")).toBeTruthy();
  expect(button("Tentar novamente")).toBeTruthy();
  vi.doUnmock("../packages/engineering/src");
  await settled();
});
test("login indisponível", async () => {
  vi.doMock("keycloak-js", () => ({
    default: class {
      async init() {
        throw Error();
      }
    },
  }));
  document.body.innerHTML = '<div id="root"></div>';
  vi.resetModules();
  await act(async () => {
    await import("../packages/app/src/main");
  });
  await waitFor(() => expect(screen.getByRole("heading", { name: "Login indisponível" })).toBeTruthy());
  expect(button("Tentar novamente")).toBeTruthy();
  await settled();
});
test("o item Equipe só aparece para quem tem algum setor para consultar", () => {
  const pages = (sectors: typeof plant.sectors, managed = false) =>
    visibleMenu({ ...plant, sectors, managed, actions: ["engineering.read", "team.open"] }).map((e) => e.page);
  expect(pages([])).toEqual(["engineering"]);
  expect(pages([], true)).toEqual([]);
  expect(pages(plant.sectors)).toEqual(["engineering", "team"]);
  expect(pages(plant.sectors, true)).toEqual(["team"]);
});
test("Estoque e Ordens de produção seguem a ação antiga na unidade legada e a do perfil na gerenciada", () => {
  const pages = (actions: Parameters<typeof visibleMenu>[0]["actions"], managed = false) =>
    visibleMenu({ ...plant, sectors: [], managed, actions }).map((e) => e.page);
  expect(pages(["stock.read", "production.read"])).toEqual(["kanban", "orders", "stock"]);
  expect(pages(["stock.unit", "orders.open"])).toEqual([]);
  expect(pages(["stock.unit", "orders.open"], true)).toEqual(["orders", "stock"]);
  expect(pages(["stock.read", "stock.open", "production.read"], true)).toEqual([]);
});
/** Varredura V07: a tela de nova OS, mesmo aberta pelo endereço, exige criar OS, como o botão "Nova OS". */
test("a nova OS pelo endereço só abre para quem cria OS", () => {
  const route = { page: "newOrder" as const, productId: "pintada", quantity: 4 };
  const unit = (actions: Parameters<typeof visibleMenu>[0]["actions"], managed = false) => ({
    ...plant,
    sectors: [],
    managed,
    actions,
  });
  expect(allowedRoute(route, unit(["production.read", "production.create"]))).toEqual(route);
  expect(allowedRoute(route, unit(["orders.open", "orders.create", "production.create"], true))).toEqual(route);
  expect(allowedRoute(route, unit(["production.read"]))).toEqual({ page: "kanban" });
  expect(allowedRoute(route, unit(["orders.open", "production.read"], true))).toEqual({ page: "orders" });
  expect(allowedRoute(route, unit(["stock.unit"], true))).toEqual({ page: "stock" });
  expect(allowedRoute({ page: "orders" }, unit(["production.read"]))).toEqual({ page: "orders" });
});
/** Varredura V21: o nome de setor sem espaço quebra dentro do cartão e da linha; a página não rola para o lado no celular. */
test("o nome longo de setor quebra na Equipe e nos Setores", () => {
  const source = (file: string) => readFileSync(resolve(__dirname, "../packages/access/src", file), "utf8");
  const css = (file: string) => source(file).replace(/\s+/g, " ");
  expect(css("team.css")).toContain(".team-person strong { min-width: 0; overflow-wrap: anywhere; }");
  expect(css("administration.css")).toContain(
    ".ua-sectors > li > span:first-child { min-width: 0; overflow-wrap: anywhere; }",
  );
  expect(source("components/TeamRoster.tsx")).toContain('import "../team.css";');
});
