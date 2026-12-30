import React from "react";
import { act, cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { EngineeringPage } from "../packages/engineering/src";
import { ApiError } from "../packages/shared/src/api/http";
import { StockPage } from "../packages/stock/src";
import { renderWithPlant } from "./support/renderWithPlant";
import { settled } from "./support/settled";

afterEach(cleanup);

const unit = { id: "un", kind: "unit", value: { code: "UN", name: "Unidade", active: true, dimension: "contagem" } };
const category = { id: "cat", kind: "category", value: { code: "CAT", name: "Chapas", active: true, dimension: "" } };
const raw = { id: "mdf", code: "MDF", name: "Placa MDF", unitId: "un", unitCode: "UN", canReceive: true };
const stockMaterial = {
  ...raw,
  category: "raw",
  usedIn: [],
  physical: "0",
  reserved: "0",
  available: "0",
  opened: true,
};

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
  fireEvent.click(screen.getByRole("button", { name: "Cadastros" }));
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
  expect(document.activeElement).toBe(within(panel).getByRole("status"));
  expect((screen.getByLabelText("Código") as HTMLInputElement).value).toBe("");
  fireEvent.click(screen.getByRole("button", { name: "UN · Unidade" }));
  await submit("Salvar alterações");
  expect(within(panel).getAllByRole("status").at(-1)?.textContent).toBe("Alterações salvas: UN · Unidade");
});

// Validação de 22/12: o item clicado no fim da lista abria um formulário fora da vista, com o foco preso na linha.
test("clicar num item da lista leva a tela e o foco ao formulário dele", async () => {
  await openCatalog(catalogApi(() => ({})));
  const scroll = vi.spyOn(Element.prototype, "scrollIntoView");
  fireEvent.click(screen.getByRole("button", { name: "UN · Unidade" }));
  expect(scroll.mock.contexts).toEqual([document.querySelector(".catalog-panel")]);
  expect(document.activeElement).toBe(screen.getByLabelText("Código"));
  // Com "reduzir movimento", a tela vai direto; sem ele, desliza.
  expect(scroll).toHaveBeenLastCalledWith({ behavior: "auto", block: "start" });
  vi.stubGlobal("matchMedia", () => ({ matches: true }));
  fireEvent.click(screen.getByRole("button", { name: "UN · Unidade" }));
  expect(scroll).toHaveBeenLastCalledWith({ behavior: "smooth", block: "start" });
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

test("o cadastro que mudou enquanto se editava mantém o digitado e vai com a revisão da tela em que a edição começou", async () => {
  const conflict = "Este cadastro mudou enquanto você editava. Recarregue para ver a versão atual.";
  const value = { code: "PIN", name: "Pinus", active: true, dimension: "", unitId: "un", categoryId: "cat" };
  let revision = 3;
  const units: unknown[] = [unit];
  const api = vi.fn(async (path: string, method?: string, body?: unknown) => {
    if (method === "POST") {
      const created = { id: "kg", kind: "unit", value: body };
      units.push(created);
      return created;
    }
    if (method === "PUT") throw new ApiError(409, conflict);
    if (path === "catalog/unit") return [...units];
    if (path === "catalog/category") return [category];
    return path === "catalog/material" ? [{ id: "pinus", kind: "material", value, revision }] : [];
  });
  renderWithPlant(<EngineeringPage />, { api, actions: ["engineering.edit"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Cadastros" }));
  type("Tipo", "material");
  fireEvent.click(screen.getByRole("button", { name: "PIN · Pinus" }));
  type("Descrição", "Pinus claro");
  // A unidade cadastrada no meio relê o catálogo, que já traz a alteração de outra pessoa.
  revision = 4;
  fireEvent.click(screen.getByRole("button", { name: "Cadastrar nova unidade" }));
  const dialog = within(screen.getByRole("dialog", { name: "Nova unidade de referência" }));
  fireEvent.change(dialog.getByLabelText("Código"), { target: { value: "KG" } });
  fireEvent.change(dialog.getByLabelText("Descrição"), { target: { value: "Quilograma" } });
  await act(async () => {
    fireEvent.click(dialog.getByRole("button", { name: "Salvar e usar" }));
  });
  expect(api.mock.calls.filter(([path]) => path === "catalog/material")).toHaveLength(2);
  revision = 5;
  // A recusa também relê a lista, sem trocar a edição aberta: reenviar repete a revisão dela.
  for (const readings of [3, 4]) {
    await submit("Salvar alterações");
    expect((await screen.findByRole("alert")).textContent).toBe(conflict);
    expect((screen.getByLabelText("Descrição") as HTMLInputElement).value).toBe("Pinus claro");
    expect(api.mock.calls.filter(([path]) => path === "catalog/material")).toHaveLength(readings);
  }
  // Abrir o item de novo parte da versão atual.
  fireEvent.click(screen.getByRole("button", { name: "PIN · Pinus" }));
  await submit("Salvar alterações");
  const typed = ["catalog/material/pinus", expect.objectContaining({ name: "Pinus claro", unitId: "kg", revision: 3 })];
  expect(api.mock.calls.filter(([, method]) => method === "PUT").map(([path, , body]) => [path, body])).toEqual([
    typed,
    typed,
    ["catalog/material/pinus", expect.objectContaining({ name: "Pinus", unitId: "un", revision: 5 })],
  ]);
  await settled();
});

test("a recusa acompanha o valor do campo: trocar o código tira a mensagem antiga, e só uma mensagem fica", async () => {
  const api = catalogApi(() => {
    throw new Error("Código já cadastrado.");
  });
  await openCatalog(api);
  await submit();
  const panel = () => within(document.querySelector(".catalog-panel") as HTMLElement);
  expect(panel().getByRole("alert").textContent).toBe("Código já cadastrado.");
  expect(screen.getByLabelText("Código").getAttribute("aria-invalid")).toBe("true");
  expect(screen.getByLabelText("Descrição").getAttribute("aria-invalid")).toBe("false");
  // Só espaços: o navegador barra e nada é enviado; a recusa antiga não fica junto do balão.
  type("Código", "   ");
  expect(panel().queryByText("Código já cadastrado.")).toBeNull();
  type("Código", "KG-2");
  expect(panel().queryByRole("alert")).toBeNull();
  expect(api.mock.calls.filter(([, method]) => method === "POST" || method === "PUT")).toHaveLength(1);
});

test("avisa na página o produto novo depois de fechar o painel", async () => {
  const api = catalogApi((path, body) => ({ id: "p2", kind: "product", value: body }));
  renderWithPlant(<EngineeringPage />, { api, actions: ["engineering.edit"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Novo produto" }));
  type("Código", "P2");
  type("Descrição", "Kit novo");
  await submit();
  expect(document.querySelector(".catalog-panel")).toBeNull();
  expect(screen.getByText("Produto cadastrado: P2 · Kit novo. Monte a ficha abaixo.")).toBeTruthy();
});

test.each([
  ["Matéria-prima", "Cadastrar material", "material"],
  ["Produtos intermediários", "Cadastrar produto intermediário", "intermediateProduct"],
  ["Produtos", "Cadastrar produto", "product"],
  ["Peças", "Cadastrar peça", "part"],
])("a aba %s abre o cadastro da Engenharia com o tipo certo", async (tab, button, kind) => {
  renderWithPlant(<StockPage />, { api: catalogApi(() => ({})), actions: ["stock.read", "engineering.edit"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("tab", { name: tab }));
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: button }));
  expect(await screen.findByRole("heading", { name: "Cadastros" })).toBeTruthy();
  expect((screen.getByLabelText("Tipo") as HTMLSelectElement).value).toBe(kind);
  fireEvent.click(screen.getByRole("button", { name: "Cancelar cadastro" }));
  expect(screen.queryByRole("heading", { name: "Cadastros" })).toBeNull();
});

test("o estoque relê a lista e abre o material cadastrado", async () => {
  const saved = { id: "pinus", kind: "material", value: { code: "PIN", name: "Pinus", isIntermediateProduct: false } };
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
  // O item recém-cadastrado abre no lugar da tabela, com o saldo.
  expect(await screen.findByRole("heading", { name: "Pinus" })).toBeTruthy();
});

test.each([
  [{ kind: "unit", value: {} }, "Matéria-prima"],
  [{ kind: "product", value: {} }, "Produtos"],
  [{ kind: "material", value: { isIntermediateProduct: true } }, "Produtos intermediários"],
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

test("a falha ao ler o catálogo diz o que faltou e oferece Tentar novamente", async () => {
  const api = catalogApi(() => ({}));
  api.mockRejectedValueOnce(new Error("Catálogo indisponível."));
  renderWithPlant(<EngineeringPage />, { api, actions: ["engineering.edit"] });
  expect(await screen.findByText(/Não foi possível carregar os cadastros e as fichas/)).toBeTruthy();
  expect(screen.queryByRole("tab")).toBeNull();
  await submit("Tentar novamente");
  expect(screen.getByRole("tab", { name: "Produto", selected: true })).toBeTruthy();
  expect(screen.queryByText(/Não foi possível carregar/)).toBeNull();
});

test("Cancelar cadastro fecha o painel e devolve o foco ao botão que o abriu", async () => {
  renderWithPlant(<EngineeringPage />, { api: catalogApi(() => ({})), actions: ["engineering.edit"] });
  const opener = await screen.findByRole("button", { name: "Cadastros" });
  await act(async () => {});
  opener.focus();
  fireEvent.click(opener);
  expect(document.activeElement).toBe(screen.getByLabelText("Tipo"));
  fireEvent.click(screen.getByRole("button", { name: "Cancelar cadastro" }));
  expect(document.querySelector(".catalog-panel")).toBeNull();
  expect(document.activeElement).toBe(opener);
});

test.each([
  ["Produto", "Novo produto", "Produto cadastrado: ", "product"],
  ["Kit", "Novo kit", "Kit cadastrado: ", "product"],
  ["Produto intermediário", "Novo produto intermediário", "Produto intermediário cadastrado: ", "material"],
  ["Peça", "Nova peça", "Peça cadastrada: ", "part"],
])("na aba %s, %s cadastra o tipo dela e abre a ficha do item criado", async (tab, button, confirmation, stored) => {
  const created: unknown[] = [];
  const base = catalogApi((_, body) => {
    const item = { id: "novo", kind: stored, value: body };
    created.push(item);
    return item;
  });
  const api = vi.fn(async (path: string, method?: string, body?: unknown) => {
    if (!method && path === "catalog/" + stored) return [...created];
    if (!method && path.endsWith("/draft")) return { draft: null };
    return base(path, method, body);
  });
  renderWithPlant(<EngineeringPage />, { api, actions: ["engineering.edit"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("tab", { name: tab }));
  fireEvent.click(screen.getByRole("button", { name: button }));
  type("Código", "N-1");
  type("Descrição", "Item novo");
  if (stored === "material") {
    type("Família do material", "cat");
    type("Unidade de referência", "un");
  }
  await submit();
  expect(document.querySelector(".catalog-panel")).toBeNull();
  expect(screen.getByText(confirmation + "N-1 · Item novo. Monte a ficha abaixo.")).toBeTruthy();
  // O botão que abriu o painel saiu com a ficha anterior: o foco vai para a confirmação.
  expect(document.activeElement?.textContent).toBe(confirmation + "N-1 · Item novo. Monte a ficha abaixo.");
  expect(screen.getByRole<HTMLInputElement>("combobox", { name: tab }).value).toBe("N-1 · Item novo");
});

test("a lista de cadastros é uma tabela com unidade e situação, e diz quando a busca não acha nada", async () => {
  const value = { code: "PIN", name: "Pinus", active: false, unitId: "un", categoryId: "cat" };
  const base = catalogApi(() => ({}));
  const api = vi.fn(async (path: string) =>
    path === "catalog/material" ? [{ id: "pinus", kind: "material", value }] : base(path),
  );
  renderWithPlant(<EngineeringPage />, { api, actions: ["engineering.edit"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Cadastros" }));
  const table = screen.getByRole("table", { name: "Itens cadastrados · Matéria-prima" });
  expect(
    within(table)
      .getAllByRole("columnheader")
      .map((head) => head.textContent),
  ).toEqual(["Código", "Descrição", "Unidade", "Situação"]);
  expect(
    within(table)
      .getAllByRole("cell")
      .map((cell) => cell.textContent),
  ).toEqual(["PIN", "Pinus", "UN", "Inativo"]);
  type("Filtrar itens cadastrados", "carvalho");
  expect(screen.getByText("Nenhum item com esse código ou descrição.")).toBeTruthy();
  type("Tipo", "part");
  expect(screen.getByText("Nenhum item cadastrado neste tipo.")).toBeTruthy();
});

test("o cadastro em branco diz o que falta debaixo de cada campo e leva ao primeiro", async () => {
  const write = vi.fn();
  renderWithPlant(<EngineeringPage />, { api: catalogApi(write), actions: ["engineering.edit"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Cadastros" }));
  await submit();
  expect(screen.getAllByRole("alert").map((alert) => alert.textContent)).toEqual([
    "Informe código.",
    "Informe descrição.",
    "Escolha a família do material.",
    "Escolha a unidade de referência.",
  ]);
  const code = screen.getByLabelText("Código");
  expect(document.activeElement).toBe(code);
  expect(code.getAttribute("aria-invalid")).toBe("true");
  type("Código", "MP-1");
  expect(screen.queryByText("Informe código.")).toBeNull();
  expect(write).not.toHaveBeenCalled();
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
  fireEvent.click(screen.getByRole("button", { name: "Cadastros" }));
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

/** Achado 5 do manual: a Dimensão tem a mesma lista no cadastro e na janela do botão "+". */
test("a unidade escolhe a dimensão da mesma lista da janela, e a antiga fora dela continua na edição", async () => {
  const listed = ["Contagem", "Massa", "Comprimento", "Área", "Volume"];
  const old = { ...unit, id: "hr", value: { ...unit.value, code: "HR", name: "Hora", dimension: "tempo" } };
  const typed = { ...unit, id: "kg", value: { ...unit.value, code: "KG", name: "Quilo", dimension: "Massa" } };
  const base = catalogApi((_, body) => ({ id: "hr", kind: "unit", value: body }));
  const api = vi.fn((path: string, method?: string, body?: unknown) =>
    path === "catalog/unit" ? Promise.resolve([unit, old, typed]) : base(path, method, body),
  );
  renderWithPlant(<EngineeringPage />, { api, actions: ["engineering.edit"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Cadastros" }));
  type("Tipo", "unit");
  const dimension = () => screen.getByLabelText<HTMLSelectElement>("Dimensão");
  const options = () => [...dimension().options].map((option) => option.text);
  expect(options()).toEqual(["Selecione", ...listed]);
  expect(dimension().required).toBe(true);
  fireEvent.click(screen.getByRole("button", { name: "HR · Hora" }));
  expect(options()).toEqual(["Selecione", ...listed, "Tempo"]);
  expect(dimension().value).toBe("tempo");
  fireEvent.click(screen.getByRole("button", { name: "KG · Quilo" }));
  expect([dimension().value, ...options()]).toEqual(["massa", "Selecione", ...listed]);
  type("Tipo", "material");
  fireEvent.click(screen.getByRole("button", { name: "Cadastrar nova unidade" }));
  const dialog = within(screen.getByRole("dialog", { name: "Nova unidade de referência" }));
  expect([...dialog.getByLabelText<HTMLSelectElement>("Dimensão").options].map((option) => option.text)).toEqual([
    "Selecione",
    ...listed,
  ]);
});

/** API do catálogo que registra as exclusões; `refuse` faz o servidor recusar com a mensagem do domínio. */
function removalApi(refuse?: string) {
  const removed: string[] = [];
  let units = [unit];
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "DELETE") {
      if (refuse) throw new Error(refuse);
      removed.push(path);
      units = [];
      return undefined;
    }
    if (path === "catalog/unit") return units;
    return [];
  });
  return { api, removed };
}

async function editUnit(
  api: ReturnType<typeof removalApi>["api"],
  actions: Parameters<typeof renderWithPlant>[1]["actions"],
) {
  renderWithPlant(<EngineeringPage />, { api, actions });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Cadastros" }));
  type("Tipo", "unit");
  fireEvent.click(screen.getByRole("button", { name: "UN · Unidade" }));
}

test("só o administrador vê Excluir cadastro", async () => {
  await editUnit(removalApi().api, ["engineering.edit"]);
  expect(screen.getByRole("button", { name: "Salvar alterações" })).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Excluir cadastro" })).toBeNull();
});

test("o administrador confirma a exclusão, e Manter cadastro desiste sem chamar o servidor", async () => {
  const { api, removed } = removalApi();
  await editUnit(api, ["engineering.edit", "admin.open"]);
  fireEvent.click(screen.getByRole("button", { name: "Excluir cadastro" }));
  const dialog = screen.getByRole("dialog", { name: "Excluir cadastro?" });
  expect(dialog.textContent).toContain("UN · Unidade será excluído de vez. Para só tirá-lo de uso, desmarque Ativo.");
  fireEvent.click(within(dialog).getByRole("button", { name: "Manter cadastro" }));
  expect(screen.queryByRole("dialog")).toBeNull();
  expect(removed).toEqual([]);
  fireEvent.click(screen.getByRole("button", { name: "Excluir cadastro" }));
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name: "Excluir" }));
  });
  expect(removed).toEqual(["catalog/unit/un"]);
  const panel = document.querySelector(".catalog-panel") as HTMLElement;
  expect(within(panel).getByRole("status").textContent).toBe("Cadastro excluído: UN · Unidade");
  expect(screen.queryByRole("button", { name: "UN · Unidade" })).toBeNull();
  expect(screen.queryByRole("button", { name: "Excluir cadastro" })).toBeNull();
});

test("cadastro em uso: a recusa do servidor aparece no painel e o item continua em edição", async () => {
  const refusal = "UN já foi usado em outros registros. Desative o cadastro em vez de excluí-lo";
  await editUnit(removalApi(refusal).api, ["engineering.edit", "admin.open"]);
  fireEvent.click(screen.getByRole("button", { name: "Excluir cadastro" }));
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name: "Excluir" }));
  });
  expect(screen.getByRole("alert").textContent).toBe(refusal);
  expect(screen.getByText(/Editando UN · Unidade/)).toBeTruthy();
});

test("excluído pelo cadastro do estoque, o material sai da tabela de saldos", async () => {
  const pine = { id: "pinus", kind: "material", value: { code: "PIN", name: "Pinus", active: true, dimension: "" } };
  let catalog = [pine];
  let materials = [stockMaterial, { ...stockMaterial, id: "pinus", code: "PIN", name: "Pinus" }];
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "DELETE") {
      catalog = [];
      materials = [stockMaterial];
      return undefined;
    }
    if (path === "catalog/material") return catalog;
    if (path === "stock/materials") return materials;
    return [];
  });
  renderWithPlant(<StockPage />, { api, actions: ["stock.read", "engineering.edit", "admin.open"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Cadastrar material" }));
  fireEvent.click(await screen.findByRole("button", { name: "PIN · Pinus" }));
  fireEvent.click(screen.getByRole("button", { name: "Excluir cadastro" }));
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name: "Excluir" }));
  });
  expect(screen.getByText("Cadastro excluído: PIN · Pinus")).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Cancelar cadastro" }));
  expect(screen.getAllByRole("button", { name: /^Ver / }).map((button) => button.textContent)).toEqual(["Placa MDF"]);
});

/** Abre o cadastro de matéria-prima da Engenharia e preenche o material Pinus, na unidade UN. */
async function newMaterial(api: ReturnType<typeof catalogApi>, actions: string[]) {
  renderWithPlant(<EngineeringPage />, { api, actions: actions as never[] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Cadastros" }));
  type("Tipo", "material");
  type("Código", "PIN");
  type("Descrição", "Pinus");
  type("Família do material", "cat");
}

test("o preço por unidade vai para Compras na fábrica em uso, depois de salvar a matéria-prima", async () => {
  const writes: [string, unknown][] = [];
  const api = catalogApi((path, body) => {
    writes.push([path, body]);
    return path === "catalog/material"
      ? { id: "pinus", kind: "material", value: body }
      : { unitPrice: "12.50", source: "typed", date: "2026-12-08" };
  });
  await newMaterial(api, ["engineering.edit", "purchases.write"]);
  expect(screen.getByLabelText("Preço por unidade (R$ por unidade)")).toBeTruthy();
  type("Unidade de referência", "un");
  type("Preço por unidade (R$ por UN)", "12,5");
  await submit();
  expect(writes.map(([path]) => path)).toEqual(["catalog/material", "purchases/prices/pinus"]);
  expect(writes[1][1]).toEqual({ unitId: "un", unitPrice: "12.5" });
  expect(screen.getByText("Cadastro salvo: PIN · Pinus. Preço salvo.")).toBeTruthy();
  expect((screen.getByLabelText("Preço por unidade (R$ por unidade)") as HTMLInputElement).value).toBe("");
  type("Tipo", "intermediateProduct");
  expect(screen.queryByLabelText(/Preço por unidade/)).toBeNull();
});

test("se a compra do mesmo dia continua valendo, o cadastro diz isso junto com o salvo", async () => {
  const api = catalogApi((path, body) =>
    path === "catalog/material"
      ? { id: "pinus", kind: "material", value: body }
      : { unitPrice: "13.00", source: "purchase", date: "2026-12-07" },
  );
  await newMaterial(api, ["engineering.edit", "purchases.write"]);
  type("Unidade de referência", "un");
  type("Preço por unidade (R$ por UN)", "11");
  await submit();
  expect(
    screen.getByText("Cadastro salvo: PIN · Pinus. Preço salvo, mas a compra de 07/12/2026 continua valendo."),
  ).toBeTruthy();
});

test("em branco o preço fica como está em Compras, e quem não altera preços não vê o campo", async () => {
  const paths: string[] = [];
  const api = catalogApi((path, body) => {
    paths.push(path);
    return { id: "pinus", kind: "material", value: body };
  });
  await newMaterial(api, ["engineering.edit", "purchases.write"]);
  type("Unidade de referência", "un");
  await submit();
  expect(paths).toEqual(["catalog/material"]);
  cleanup();
  await newMaterial(api, ["engineering.edit"]);
  expect(screen.queryByLabelText(/Preço por unidade/)).toBeNull();
});

test("se Compras recusa o preço, o painel avisa que o cadastro foi salvo sem ele", async () => {
  const api = catalogApi((path, body) => {
    if (path.startsWith("purchases/")) throw new Error("Sem concessão na fábrica");
    return { id: "pinus", kind: "material", value: body };
  });
  await newMaterial(api, ["engineering.edit", "purchases.write"]);
  type("Unidade de referência", "un");
  type("Preço por unidade (R$ por UN)", "12,5");
  await submit();
  expect(screen.getByRole("alert").textContent).toBe(
    "Cadastro salvo, mas o preço não foi gravado: Sem concessão na fábrica. Informe o preço em Compras.",
  );
  expect((screen.getByLabelText("Código") as HTMLInputElement).value).toBe("");
});

test("o produto intermediário com ficha publicada não leva preço no cadastro: o aviso diz que o custo é calculado pela ficha", async () => {
  const value = { code: "PBP", name: "Placa branca pintada", active: true, unitId: "un", isIntermediateProduct: true };
  const painted = { id: "pintada", kind: "material", value };
  const loose = { id: "solta", kind: "material", value: { ...value, code: "PBS", name: "Placa sem ficha" } };
  const api = vi.fn(async (path: string) => {
    if (path === "catalog/unit") return [unit];
    if (path === "catalog/material") return [painted, loose];
    if (path === "intermediate-products/pintada/versions") return [1];
    return [];
  });
  renderWithPlant(<EngineeringPage />, { api, actions: ["engineering.edit", "purchases.write"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Cadastros" }));
  type("Tipo", "intermediateProduct");
  fireEvent.click(screen.getByRole("button", { name: "PBP · Placa branca pintada" }));
  const notice = "O custo deste produto intermediário é calculado pela ficha publicada; ele não aceita preço digitado.";
  expect(await screen.findByText(notice)).toBeTruthy();
  // Reclassificado como matéria-prima sem salvar, ele continua com a ficha publicada: o campo de preço não aparece.
  type("Tipo", "material");
  expect(screen.getByText(notice)).toBeTruthy();
  expect(screen.queryByLabelText(/Preço por unidade/)).toBeNull();
  type("Tipo", "intermediateProduct");
  fireEvent.click(screen.getByRole("button", { name: "PBS · Placa sem ficha" }));
  await act(async () => {});
  expect(screen.queryByText(notice)).toBeNull();
  const reads = api.mock.calls.map(([path]) => path).filter((path) => path.startsWith("intermediate-products/"));
  expect(new Set(reads)).toEqual(
    new Set(["intermediate-products/pintada/versions", "intermediate-products/solta/versions"]),
  );
});

test("o preço acima do teto para antes de salvar o cadastro, com o campo marcado e o aviso do teto", async () => {
  const paths: string[] = [];
  const api = catalogApi((path, body) => {
    paths.push(path);
    return { id: "pinus", kind: "material", value: body };
  });
  await newMaterial(api, ["engineering.edit", "purchases.write"]);
  type("Unidade de referência", "un");
  const price = () => screen.getByLabelText("Preço por unidade (R$ por UN)");
  type("Preço por unidade (R$ por UN)", "99999999999999");
  await submit();
  expect(screen.getByRole("alert").textContent).toBe("Informe o preço por unidade de até R$\u00a01.000.000.000,00.");
  expect(price().getAttribute("aria-invalid")).toBe("true");
  expect(paths).toEqual([]);
  type("Preço por unidade (R$ por UN)", "1000000000");
  expect(price().getAttribute("aria-invalid")).toBe("false");
  await submit();
  expect(paths).toEqual(["catalog/material", "purchases/prices/pinus"]);
});

/** O Pinus cadastrado, com o preço em uso que [inUse] diz; as gravações vão para [writes] e o preço gravado vale R$ 120. */
function pricedApi(inUse: unknown, writes: [string, unknown][]) {
  const pinus = {
    id: "pinus",
    kind: "material",
    value: { code: "PIN", name: "Pinus", active: true, unitId: "un", categoryId: "cat" },
  };
  return vi.fn(async (path: string, method?: string, body?: unknown) => {
    if (method === "POST" || method === "PUT") {
      writes.push([path, body]);
      return path.startsWith("catalog/")
        ? { ...pinus, value: body }
        : { unitPrice: "120.00", source: "typed", date: "2026-12-11" };
    }
    if (path === "catalog/unit") return [unit];
    if (path === "catalog/category") return [category];
    if (path === "catalog/material") return [pinus];
    if (path === "purchases/summary?materialId=pinus")
      return { quantity: "0", amount: "0.00", last: null, average: null, priceInUse: inUse };
    return [];
  });
}

async function editPinus(api: ReturnType<typeof pricedApi>, actions = ["engineering.edit", "purchases.write"]) {
  renderWithPlant(<EngineeringPage />, { api, actions: actions as never[] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Cadastros" }));
  type("Tipo", "material");
  fireEvent.click(screen.getByRole("button", { name: "PIN · Pinus" }));
  await settled();
}

const typedPrice = { unitPrice: "117.10", source: "typed", date: "2026-12-10", supplier: null };

test("ao editar a matéria-prima, o campo de preço abre com o preço em uso e salvar sem mexer não grava preço", async () => {
  const writes: [string, unknown][] = [];
  await editPinus(pricedApi(typedPrice, writes));
  const field = () => screen.getByLabelText("Preço por unidade (R$ por UN)") as HTMLInputElement;
  await waitFor(() => expect(field().value).toBe("117,10"));
  // "117,1" é o mesmo preço escrito de outro jeito: também não grava.
  type("Preço por unidade (R$ por UN)", "117,1");
  await submit("Salvar alterações");
  expect(writes.map(([path]) => path)).toEqual(["catalog/material/pinus"]);
  expect(screen.getByText("Alterações salvas: PIN · Pinus")).toBeTruthy();
  expect((screen.getByLabelText("Preço por unidade (R$ por unidade)") as HTMLInputElement).value).toBe("");
  await settled();
});

test("ao editar a matéria-prima, o preço mudado no campo vai para Compras", async () => {
  const writes: [string, unknown][] = [];
  await editPinus(pricedApi(typedPrice, writes));
  await waitFor(() =>
    expect((screen.getByLabelText("Preço por unidade (R$ por UN)") as HTMLInputElement).value).toBe("117,10"),
  );
  type("Preço por unidade (R$ por UN)", "120");
  await submit("Salvar alterações");
  expect(writes.map(([path]) => path)).toEqual(["catalog/material/pinus", "purchases/prices/pinus"]);
  expect(writes[1][1]).toEqual({ unitId: "un", unitPrice: "120" });
  await settled();
});

test("o preço em uso de uma compra também abre no campo; sem preço em uso, o campo fica vazio", async () => {
  const bought = { unitPrice: "14.00", source: "purchase", date: "2026-12-05", supplier: "Madeireira" };
  await editPinus(pricedApi(bought, []));
  await waitFor(() =>
    expect((screen.getByLabelText("Preço por unidade (R$ por UN)") as HTMLInputElement).value).toBe("14,00"),
  );
  cleanup();
  const api = pricedApi(null, []);
  await editPinus(api);
  await act(async () => {});
  expect((screen.getByLabelText("Preço por unidade (R$ por UN)") as HTMLInputElement).value).toBe("");
  expect(api.mock.calls.map(([path]) => path)).toContain("purchases/summary?materialId=pinus");
  await settled();
});

test("quem não altera preços nem lê o preço em uso no cadastro", async () => {
  const api = pricedApi(typedPrice, []);
  await editPinus(api, ["engineering.edit"]);
  await act(async () => {});
  expect(screen.queryByLabelText(/Preço por unidade/)).toBeNull();
  expect(api.mock.calls.map(([path]) => path).filter((path) => path.startsWith("purchases/"))).toEqual([]);
  await settled();
});

test("o item inativo aparece marcado como inativo em Itens cadastrados", async () => {
  const off = { id: "off", kind: "unit", value: { ...unit.value, code: "CX", name: "Caixa", active: false } };
  const api = vi.fn(async (path: string) => (path === "catalog/unit" ? [unit, off] : []));
  renderWithPlant(<EngineeringPage />, { api, actions: ["engineering.edit"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Cadastros" }));
  type("Tipo", "unit");
  expect(screen.getByRole("button", { name: "CX · Caixa · inativo" })).toBeTruthy();
  expect(screen.getByRole("row", { name: /CX.*Inativo$/ })).toBeTruthy();
  expect(screen.getByRole("row", { name: /UN.*Ativo$/ })).toBeTruthy();
});

test("a mensagem do item salvo some ao abrir outro item: o painel fala sempre do que está na tela", async () => {
  const other = { id: "cx", kind: "unit", value: { ...unit.value, code: "CX", name: "Caixa" } };
  const api = vi.fn(async (path: string, method?: string, body?: unknown) => {
    if (method === "PUT") return { id: "un", kind: "unit", value: body };
    return path === "catalog/unit" ? [unit, other] : [];
  });
  renderWithPlant(<EngineeringPage />, { api, actions: ["engineering.edit"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Cadastros" }));
  type("Tipo", "unit");
  fireEvent.click(screen.getByRole("button", { name: "UN · Unidade" }));
  await submit("Salvar alterações");
  const panel = within(document.querySelector(".catalog-panel") as HTMLElement);
  expect(panel.getByText("Alterações salvas: UN · Unidade")).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "CX · Caixa" }));
  expect(panel.getByText(/Editando CX · Caixa/)).toBeTruthy();
  expect(panel.queryByText("Alterações salvas: UN · Unidade")).toBeNull();
});

test("código ou descrição só com espaços, ou longos demais, dizem o que está errado e nada é enviado", async () => {
  const api = catalogApi((path, body) => ({ id: "kg", kind: "unit", value: body }));
  await openCatalog(api);
  const code = screen.getByLabelText("Código") as HTMLInputElement;
  const name = screen.getByLabelText("Descrição") as HTMLInputElement;
  type("Código", "   ");
  type("Descrição", "x".repeat(165));
  expect(code.validationMessage).toBe("Informe código.");
  expect(name.validationMessage).toBe("Informe descrição de até 160 caracteres (tem 165).");
  // O colado longo não é cortado calado: o campo fica como foi digitado e marcado.
  expect(name.value).toHaveLength(165);
  expect(name.getAttribute("aria-invalid")).toBe("true");
  await submit();
  expect(api.mock.calls.filter(([, method]) => method === "POST")).toHaveLength(0);
  type("Código", "KG");
  type("Descrição", "Quilo");
  expect(code.validationMessage).toBe("");
  expect(name.getAttribute("aria-invalid")).toBe("false");
  await submit();
  expect(api.mock.calls.filter(([, method]) => method === "POST")).toHaveLength(1);
});

test("Cadastros no topo da Engenharia abre o cadastro de materiais, e salvar produtos em sequência mantém o painel", async () => {
  const api = catalogApi((path, body) => ({ id: body.code, kind: "product", value: body }));
  renderWithPlant(<EngineeringPage />, { api, actions: ["engineering.edit"] });
  await act(async () => {});
  fireEvent.click(screen.getByRole("button", { name: "Cadastros" }));
  expect((screen.getByLabelText("Tipo") as HTMLSelectElement).value).toBe("material");
  type("Tipo", "product");
  for (const [code, name] of [
    ["P2", "Kit novo"],
    ["P3", "Kit seguinte"],
  ]) {
    type("Código", code);
    type("Descrição", name);
    await submit();
    const panel = within(document.querySelector(".catalog-panel") as HTMLElement);
    expect(panel.getByRole("status").textContent).toBe("Cadastro salvo: " + code + " · " + name);
    expect((screen.getByLabelText("Tipo") as HTMLSelectElement).value).toBe("product");
  }
  expect(api.mock.calls.filter(([, method]) => method === "POST")).toHaveLength(2);
});
