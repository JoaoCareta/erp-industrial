import React from "react";
import { afterEach, expect, test, vi } from "vitest";
import { act, cleanup, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { AppShell as Workspace } from "../packages/app/src/AppShell";
import { visibleMenu } from "../packages/app/src/menu";
import { checkNotNull } from "./support/checkNotNull";
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.resetModules();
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
  sectors: [{ id: "corte", name: "Corte" }],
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
  expect(menu.getByRole("button", { name: "Equipe", current: "page" })).toBeTruthy();
  await click("Engenharia");
  expect(menu.getByRole("button", { name: "Engenharia", current: "page" })).toBeTruthy();
  expect(screen.getByRole("heading", { name: "Engenharia", level: 1 })).toBeTruthy();
});
test("UI-A1 carregamento, equipe, lista vazia, erro e saída", async () => {
  const logout = vi.fn(),
    token = vi.fn(async () => "jwt");
  let finish!: (rows: unknown[]) => void;
  const pendingTeam = new Promise<unknown[]>((resolve) => {
    finish = resolve;
  });
  useFetch(() => pendingTeam);
  render(<Workspace token={token} logout={logout} />);
  await screen.findByText("Carregando equipe…");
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
  expect(screen.getByText("Equipe vazia")).toBeTruthy();
  useFetch(() => new Response("{}", { status: 500 }));
  await act(async () => {
    window.dispatchEvent(new Event("focus"));
  });
  expect(screen.getByRole("alert").textContent).toContain("Não foi possível carregar a equipe.");
  useFetch(() => []);
  await click("Tentar novamente");
  expect(screen.getByText("Equipe vazia")).toBeTruthy();
  await click("Sair");
  expect(logout).toHaveBeenCalled();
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
  await screen.findByLabelText("Trocar unidade");
  const groupAtSignOut = () =>
    within(checkNotNull(button("Sair").parentElement, "grupo do botão Sair")).getByRole("definition").textContent;
  field("Trocar unidade", u.id);
  expect(groupAtSignOut()).toBe(u.groupName);
  field("Trocar unidade", otherUnit.id);
  expect(groupAtSignOut()).toBe(otherUnit.groupName);
  await screen.findByText("Bruno");
  expect(screen.getByText("Ana")).toBeTruthy();
  expect(screen.getByRole("heading", { name: "Equipe de Corte" })).toBeTruthy();
  expect(screen.getByRole("heading", { name: "Equipe de Pintura" })).toBeTruthy();
  field("Setor", "corte");
  await screen.findByText("Ana");
  expect(screen.queryByText("Bruno")).toBeNull();
  units = [];
  await act(async () => {
    window.dispatchEvent(new Event("focus"));
  });
  await screen.findByText("Nenhuma unidade liberada");
  expect(screen.queryByText("Ana")).toBeNull();
});
test("entrada indisponível e conta suspensa", async () => {
  const token = vi.fn(async () => "jwt");
  token.mockRejectedValueOnce(Error());
  const app = render(<Workspace token={token} logout={() => {}} />);
  expect(await screen.findByText("Entre novamente")).toBeTruthy();
  app.unmount();
  vi.stubGlobal(
    "fetch",
    vi.fn(async () => new Response("", { status: 403 })),
  );
  render(<Workspace token={token} logout={() => {}} />);
  expect(await screen.findByText("Acesso negado")).toBeTruthy();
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
  await screen.findByRole("button", { name: "Engenharia" });
  await click("Engenharia");
  await click("Novo");
  field("Tipo", "category");
  await click("category · category");
  expect(screen.getByText(/Editando category · category/)).toBeTruthy();
  field("Descrição", "Madeira");
  await click("Salvar alterações");
  await click("Limpar campos");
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
  await act(async () => {
    field("Produto pai", "product");
  });
  await click("Fechar cadastros");
  await click("Remover peça");
  await click("Adicionar item");
  field("Peça do kit", "part");
  await click("part · part");
  await click("Cadastrar peça");
  await click("Fechar cadastros");
  field("Quantidade por kit", "2");
  const toggle = (step: string) => fireEvent.click(screen.getAllByRole("checkbox", { name: step })[0]);
  const stepCard = (step: string) => within(screen.getByRole("group", { name: step }));
  const route = () => [...document.querySelectorAll(".route-preview legend")].map((l) => l.textContent).join("");
  const stepMinutes = (step: string) =>
    stepCard(step).queryByLabelText<HTMLInputElement>("Minutos por kit")?.value ?? "";
  const setMinutes = (step: string, value: string) => {
    if (!stepCard(step).queryByLabelText("Minutos por kit")) {
      fireEvent.click(stepCard(step).getByRole("button", { name: "Incluir parâmetro" }));
      fireEvent.change(stepCard(step).getByLabelText("Nome do parâmetro"), { target: { value: "Tempo" } });
    }
    fireEvent.change(stepCard(step).getByLabelText("Minutos por kit"), { target: { value } });
  };
  toggle("pintura");
  toggle("corte");
  toggle("montagem");
  toggle("montagem");
  const paint = button("pintura"),
    cut = button("corte");
  fireEvent.dragStart(paint, { dataTransfer: { setData: vi.fn() } });
  fireEvent.dragOver(cut);
  fireEvent.drop(cut);
  fireEvent.dragEnd(paint);
  fireEvent.keyDown(paint, { key: "ArrowRight" });
  fireEvent.keyDown(cut, { key: "ArrowLeft" });
  expect(route()).toBe("cortepintura");
  for (const k of ["Espessura (mm)", "Peças por placa", "Minutos por corte"]) field(k, "2");
  expect(stepCard("corte").getByText(/Tempo calculado do corte: 1 min por kit/)).toBeTruthy();
  setMinutes("pintura", "3");
  field("Espessura (mm)", "");
  await click("Adicionar item");
  fireEvent.change(checkNotNull(screen.getAllByLabelText("Tipo de item").at(-1), "último tipo de item"), {
    target: { value: "material" },
  });
  await click("Remover material");
  await click("Adicionar item");
  fireEvent.change(checkNotNull(screen.getAllByLabelText("Tipo de item").at(-1), "último tipo de item"), {
    target: { value: "material" },
  });
  field("Matéria-prima do produto", "ausente");
  expect(screen.getByText("Nenhum item encontrado")).toBeTruthy();
  field("Matéria-prima do produto", "material");
  await click("material · material");
  await click("Cadastrar matéria-prima");
  await click("Fechar cadastros");
  field("Quantidade por produto", "0.5");
  await click("Salvar rascunho");
  field("Quantidade por kit", "3");
  field("Quantidade por kit", "2");
  await click("Salvar rascunho");
  await click("Publicar ficha");
  await click("Consultar V1");
  expect(screen.getByText("product · V1")).toBeTruthy();
  await click("Editar composição");
  expect((screen.getByLabelText("Quantidade por kit") as HTMLInputElement).value).toBe("2");
  expect(stepMinutes("pintura")).toBe("3");
  field("Matéria-prima do produto", "");
  await act(async () => {
    field("Produto pai", "second-product");
  });
  field("Peça do kit", "part");
  await click("part · part");
  toggle("corte");
  toggle("pintura");
  expect(stepMinutes("corte")).toBe("");
  expect(stepMinutes("pintura")).toBe("");
  setMinutes("corte", "6");
  setMinutes("pintura", "1.5");
  await click("Publicar ficha");
  expect(screen.getByText("Segundo kit · V1")).toBeTruthy();
  await act(async () => {
    field("Produto pai", "product");
  });
  expect(screen.getByText("product · V1")).toBeTruthy();
  await click("Editar composição");
  expect(stepMinutes("pintura")).toBe("3");
  await act(async () => {
    field("Produto pai", "second-product");
  });
  await click("Editar composição");
  expect(stepMinutes("corte")).toBe("6");
  expect(stepMinutes("pintura")).toBe("1.5");
  await act(async () => {
    field("Produto pai", "");
  });
  await click("Novo");
  field("Código", "P2");
  field("Descrição", "Kit novo");
  await click("Salvar cadastro");
  expect(screen.getByLabelText("Peça do kit")).toBeTruthy();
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
  await act(async () => {
    await import("../packages/app/src/main");
  });
  await screen.findByText("Equipe vazia");
  await click("Sair");
  expect(updateToken).toHaveBeenCalledWith(15);
  expect(logout).toHaveBeenCalled();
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
  await act(async () => {
    await import("../packages/app/src/main");
  });
  await waitFor(() => expect(screen.getByText(/Login indisponível/)).toBeTruthy());
});
test("o item Equipe só aparece para quem tem algum setor para consultar", () => {
  const pages = (sectors: typeof plant.sectors, managed = false) =>
    visibleMenu({ ...plant, sectors, managed, actions: ["engineering.read", "team.open"] }).map((e) => e.page);
  expect(pages([])).toEqual(["engineering"]);
  expect(pages([], true)).toEqual([]);
  expect(pages(plant.sectors)).toEqual(["team", "engineering"]);
  expect(pages(plant.sectors, true)).toEqual(["team"]);
});
test("Estoque e Ordens de produção seguem a ação antiga na unidade legada e a do perfil na gerenciada", () => {
  const pages = (actions: Parameters<typeof visibleMenu>[0]["actions"], managed = false) =>
    visibleMenu({ ...plant, sectors: [], managed, actions }).map((e) => e.page);
  expect(pages(["stock.read", "production.read"])).toEqual(["stock", "kanban", "orders"]);
  expect(pages(["stock.unit", "orders.open"])).toEqual([]);
  expect(pages(["stock.unit", "orders.open"], true)).toEqual(["stock", "orders"]);
  expect(pages(["stock.read", "stock.open", "production.read"], true)).toEqual([]);
});
