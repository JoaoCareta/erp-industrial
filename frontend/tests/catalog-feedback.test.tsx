import React from "react";
import { act, cleanup, fireEvent, screen, within } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { EngineeringPage } from "../src/engineering";
import { StockPage } from "../src/stock";
import { renderWithPlant } from "./support/renderWithPlant";

afterEach(cleanup);

const unit = { id: "un", kind: "unit", value: { code: "UN", name: "Unidade", active: true, dimension: "contagem" } };
const category = { id: "cat", kind: "category", value: { code: "CAT", name: "Chapas", active: true, dimension: "" } };
const raw = { id: "mdf", code: "MDF", name: "Placa MDF", unitId: "un", unitCode: "UN", canReceive: true };
const stockMaterial = { ...raw, category: "raw", parents: [], subproducts: [] };

/** API em memória: o catálogo responde às leituras e `write` decide o resultado da gravação. */
function catalogApi(write: (path: string, body: { code: string }) => unknown, materials = [stockMaterial]) {
  return vi.fn(async (path: string, method?: string, body?: unknown) => {
    if (method === "POST" || method === "PUT") return write(path, body as { code: string });
    if (path === "catalog/unit") return [unit];
    if (path === "catalog/category") return [category];
    if (path === "stock/materials") return materials;
    if (path.startsWith("stock/materials/"))
      return { physical: "0", reserved: "0", available: "0", unitCode: "UN", movements: [] };
    return [];
  });
}

const type = (label: string, value: string) => fireEvent.change(screen.getByLabelText(label), { target: { value } });
const submit = (name = "Salvar cadastro") =>
  act(async () => {
    fireEvent.click(screen.getByRole("button", { name }));
  });

async function openCatalog(api: ReturnType<typeof catalogApi>) {
  renderWithPlant(<EngineeringPage />, { api, actions: ["engineering.edit"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Novo" }));
  type("Tipo", "unit");
  type("Código", "KG");
  type("Descrição", "Quilo");
  type("Dimensão", "massa");
}

test("confirma o cadastro novo e a alteração dentro do painel", async () => {
  const api = catalogApi((path, body) => ({ id: "kg", kind: "unit", value: body }));
  await openCatalog(api);
  await submit();
  const panel = document.querySelector(".catalog-panel") as HTMLElement;
  expect(within(panel).getByRole("status").textContent).toBe("Cadastro salvo: KG · Quilo");
  expect((screen.getByLabelText("Código") as HTMLInputElement).value).toBe("");
  fireEvent.click(screen.getByRole("button", { name: "UN · Unidade" }));
  await submit("Salvar alterações");
  expect(within(panel).getAllByRole("status").at(-1)?.textContent).toBe("Alterações salvas: UN · Unidade");
});

test("mostra o erro do servidor no painel e mantém o que foi digitado", async () => {
  const api = catalogApi(() => {
    throw new Error("Código já cadastrado.");
  });
  await openCatalog(api);
  await submit();
  const alert = within(document.querySelector(".catalog-panel") as HTMLElement).getByRole("alert");
  expect(alert.textContent).toBe("Código já cadastrado.");
  expect((screen.getByLabelText("Código") as HTMLInputElement).value).toBe("KG");
  expect((screen.getByLabelText("Descrição") as HTMLInputElement).value).toBe("Quilo");
});

test("avisa na página o produto novo depois de fechar o painel", async () => {
  const api = catalogApi((path, body) => ({ id: "p2", kind: "product", value: body }));
  renderWithPlant(<EngineeringPage />, { api, actions: ["engineering.edit"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Novo" }));
  type("Código", "P2");
  type("Descrição", "Kit novo");
  await submit();
  expect(document.querySelector(".catalog-panel")).toBeNull();
  expect(screen.getByText("Produto cadastrado: P2 · Kit novo. Monte a ficha abaixo.")).toBeTruthy();
});

test.each([
  ["Matéria-prima", "Cadastrar material", "material"],
  ["Subprodutos", "Cadastrar subproduto", "subproduct"],
  ["Produtos", "Cadastrar produto", "product"],
])("a aba %s abre o cadastro da Engenharia com o tipo certo", async (tab, button, kind) => {
  renderWithPlant(<StockPage />, { api: catalogApi(() => ({})), actions: ["stock.read", "engineering.edit"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("tab", { name: tab }));
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: button }));
  expect(await screen.findByRole("heading", { name: "Cadastros" })).toBeTruthy();
  expect((screen.getByLabelText("Tipo") as HTMLSelectElement).value).toBe(kind);
  fireEvent.click(screen.getByRole("button", { name: "Fechar cadastros" }));
  expect(screen.queryByRole("heading", { name: "Cadastros" })).toBeNull();
});

test("o estoque relê a lista e abre o material cadastrado", async () => {
  const saved = { id: "pinus", kind: "material", value: { code: "PIN", name: "Pinus", isSubproduct: false } };
  const materials = [stockMaterial];
  const api = catalogApi(() => {
    materials.push({ ...stockMaterial, id: "pinus", code: "PIN", name: "Pinus" });
    return saved;
  }, materials);
  renderWithPlant(<StockPage />, { api, actions: ["stock.read", "engineering.edit"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Cadastrar material" }));
  await screen.findByLabelText("Código");
  type("Código", "PIN");
  type("Descrição", "Pinus");
  type("Família do material", "cat");
  type("Unidade de referência", "un");
  await submit();
  expect(screen.getByText("Cadastro salvo: PIN · Pinus")).toBeTruthy();
  expect((screen.getByLabelText("Material") as HTMLSelectElement).value).toBe("pinus");
});

test.each([
  [{ kind: "unit", value: {} }, "Matéria-prima"],
  [{ kind: "product", value: {} }, "Produtos"],
  [{ kind: "material", value: { isSubproduct: true } }, "Subprodutos"],
])("depois do cadastro o estoque abre a aba do item gravado (%o)", async (saved, tab) => {
  const api = catalogApi(() => ({ id: "novo", code: "PIN", name: "Pinus", ...saved }));
  renderWithPlant(<StockPage />, { api, actions: ["stock.read", "engineering.edit"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Cadastrar material" }));
  await screen.findByLabelText("Código");
  type("Código", "PIN");
  type("Descrição", "Pinus");
  type("Família do material", "cat");
  type("Unidade de referência", "un");
  await submit();
  expect(screen.getByRole("tab", { name: tab }).getAttribute("aria-selected")).toBe("true");
});

test("o cadastro do estoque avisa quando o catálogo não carrega", async () => {
  const api = catalogApi(() => ({}));
  api.mockImplementation(async (path: string) => {
    if (path.startsWith("catalog/")) throw new Error("offline");
    return [stockMaterial];
  });
  renderWithPlant(<StockPage />, { api, actions: ["stock.read", "engineering.edit"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Cadastrar material" }));
  expect(await screen.findByText("Não foi possível carregar os cadastros.")).toBeTruthy();
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name: "Tentar novamente" }));
  });
  expect(api.mock.calls.filter(([path]) => path === "catalog/unit")).toHaveLength(2);
});

test("quem só consulta o estoque não vê o botão de cadastro", async () => {
  renderWithPlant(<StockPage />, { api: catalogApi(() => ({})), actions: ["stock.read"] });
  await act(async () => {});
  expect(screen.queryByRole("button", { name: /Cadastrar/ })).toBeNull();
});

test("a falha ao ler o catálogo aparece no aviso da página, e Fechar cadastros recolhe o painel", async () => {
  const api = catalogApi(() => ({}));
  api.mockRejectedValueOnce(new Error("Catálogo indisponível."));
  renderWithPlant(<EngineeringPage />, { api, actions: ["engineering.edit"] });
  expect(await screen.findByText("Catálogo indisponível.")).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Novo" }));
  fireEvent.click(screen.getByRole("button", { name: "Fechar cadastros" }));
  expect(document.querySelector(".catalog-panel")).toBeNull();
});

test("o + ao lado da unidade cadastra a unidade nova e já a escolhe no material", async () => {
  const units = [unit];
  const api = vi.fn(async (path: string, method?: string, body?: unknown) => {
    if (method === "POST") {
      const saved = { id: "kg", kind: "unit", value: { ...(body as typeof unit.value), active: true } };
      units.push(saved);
      return saved;
    }
    if (path === "catalog/unit") return units;
    if (path === "catalog/category") return [category];
    return [];
  });
  renderWithPlant(<EngineeringPage />, { api, actions: ["engineering.edit"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Novo" }));
  type("Tipo", "material");
  fireEvent.click(screen.getByRole("button", { name: "Cadastrar nova unidade" }));
  const dialog = screen.getByRole("dialog", { name: "Nova unidade de referência" });
  expect(within(dialog).getByText("Já cadastradas: UN · Unidade")).toBeTruthy();
  fireEvent.change(within(dialog).getByLabelText("Código"), { target: { value: "KG" } });
  fireEvent.change(within(dialog).getByLabelText("Descrição"), { target: { value: "Quilograma" } });
  fireEvent.change(within(dialog).getByLabelText("Dimensão"), { target: { value: "massa" } });
  await act(async () => {
    fireEvent.click(within(dialog).getByRole("button", { name: "Salvar e usar" }));
  });
  expect(api).toHaveBeenCalledWith("catalog/unit", "POST", {
    code: "KG",
    name: "Quilograma",
    active: true,
    dimension: "massa",
  });
  expect(screen.queryByRole("dialog")).toBeNull();
  expect((screen.getByLabelText("Unidade de referência") as HTMLSelectElement).value).toBe("kg");
});
