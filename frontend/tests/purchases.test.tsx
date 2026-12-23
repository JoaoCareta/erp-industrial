import React from "react";
import { cleanup, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { PurchasesPage } from "../packages/purchasing/src";
import { renderWithPlant } from "./support/renderWithPlant";
import { ApiError } from "../packages/shared/src/api/http";
import { DEFAULT_TIME_ZONE, formatDate, todayIn } from "../packages/shared/src/format/dates";

afterEach(() => {
  cleanup();
  sessionStorage.clear();
});

const material = { id: "mdf", name: "Placa", unitId: "un", unitCode: "PL", canReceive: true };
const purchase = (id: string, supplier: string) => ({
  id,
  materialId: "mdf",
  date: "2026-11-27",
  supplier,
  quantity: "10",
  amount: "140",
  reversed: false,
});

async function field(label: string, value: string) {
  fireEvent.change(await screen.findByLabelText(label, { exact: true }), { target: { value } });
}

test("a compra com resposta perdida é reenviada com a mesma chave e os mesmos dados", async () => {
  const puts: [string, unknown][] = [];
  const api = vi.fn(async (path: string, method?: string, body?: unknown) => {
    if (method === "PUT") {
      puts.push([path, body]);
      if (puts.length === 1) throw new Error("rede");
      return {};
    }
    return path === "purchases/materials" ? [material] : { items: [], next: null };
  });
  renderWithPlant(<PurchasesPage />, { api, actions: ["purchases.write"] });
  await field("Matéria-prima", "mdf|un");
  await field("Fornecedor", "Serraria");
  await field("Data da compra", "2026-11-27");
  await field("Quantidade comprada", "10");
  await field("Valor total (R$)", "140");
  fireEvent.click(await screen.findByRole("button", { name: "Registrar compra" }));
  expect(await screen.findByText(/Resultado pendente/)).toBeTruthy();
  fireEvent.click(await screen.findByRole("button", { name: "Reenviar registrar compra" }));
  expect(await screen.findByText("Registro confirmado.")).toBeTruthy();
  expect(puts).toHaveLength(2);
  expect(puts[1]).toEqual(puts[0]);
  expect(puts[0][1]).toEqual({
    materialId: "mdf",
    unitId: "un",
    supplier: "Serraria",
    date: "2026-11-27",
    quantity: "10",
    amount: "140",
  });
  expect(screen.getByRole("button", { name: "Registrar compra" })).toBeTruthy();
});

test("o histórico de compras anda para as mais antigas pelo cursor e volta às mais recentes", async () => {
  const api = vi.fn(async (path: string) => {
    if (path === "purchases/materials") return [material];
    if (path === "purchases?after=c1") return { items: [purchase("p2", "Serraria antiga")], next: null };
    return { items: [purchase("p1", "Serraria nova")], next: "c1" };
  });
  renderWithPlant(<PurchasesPage />, { api });
  expect(await screen.findByText(/Serraria nova/)).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Mais recentes" })).toBeNull();
  fireEvent.click(await screen.findByRole("button", { name: "Mais antigos" }));
  expect(await screen.findByText(/Serraria antiga/)).toBeTruthy();
  expect(screen.queryByText(/Serraria nova/)).toBeNull();
  expect(screen.queryByRole("button", { name: "Mais antigos" })).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Mais recentes" }));
  await waitFor(() => expect(screen.queryByText(/Serraria antiga/)).toBeNull());
  expect(screen.getByText(/Serraria nova/)).toBeTruthy();
});

/** O servidor recusa o fornecedor com mais de 100 caracteres, o período invertido e, só no resumo, o período acima de 1 ano. */
function refusing(path: string) {
  if (path === "purchases/materials") return [material];
  const query = new URLSearchParams(path.split("?")[1]);
  if ((query.get("supplier") ?? "").length > 100) throw new ApiError(400, "Busque com até 100 caracteres.");
  if (query.get("id") === "zzz") throw new ApiError(400, "Dados inválidos.");
  if ((query.get("from") ?? "") > (query.get("until") ?? "9"))
    throw new ApiError(400, "A data inicial não pode ser posterior à data final");
  if (path.startsWith("purchases/summary")) {
    if (query.get("from") === "2025-01-01") throw new ApiError(400, "O período máximo é de 1 ano");
    return { quantity: "10", amount: null, last: null, average: null };
  }
  return { items: query.get("id") ? [] : [purchase("p1", "Serraria")], next: null };
}

test("o filtro recusado mostra o motivo do servidor junto dos filtros, e Compras fica de pé", async () => {
  renderWithPlant(<PurchasesPage />, {
    api: vi.fn(async (path: string) => refusing(path)),
    actions: ["purchases.write"],
  });
  const long = "x".repeat(101);
  await field("Pesquisar fornecedor", long);
  expect((await screen.findByRole("alert")).textContent).toBe("Busque com até 100 caracteres.");
  expect(screen.getByLabelText<HTMLInputElement>("Pesquisar fornecedor").value).toBe(long);
  // Dia na fábrica, A1-27: o filtro recusado fica marcado, como na busca de integrante da equipe; só ele.
  const marked = () =>
    ["Pesquisar fornecedor", "Data inicial", "Data final"].filter(
      (label) => screen.getByLabelText(label).getAttribute("aria-invalid") === "true",
    );
  expect(marked()).toEqual(["Pesquisar fornecedor"]);
  expect(screen.getByRole("button", { name: "Registrar compra" })).toBeTruthy();
  await field("Pesquisar fornecedor", "");
  await field("Material", "mdf");
  expect(await screen.findByText(/Quantidade: 10/)).toBeTruthy();
  await field("Data inicial", "2026-12-10");
  await field("Data final", "2026-12-01");
  await waitFor(() =>
    expect(screen.getAllByRole("alert").map((a) => a.textContent)).toEqual([
      "A data inicial não pode ser posterior à data final",
    ]),
  );
  expect(marked()).toEqual(["Data inicial", "Data final"]);
  await field("Data inicial", "2025-01-01");
  expect((await screen.findByRole("alert")).textContent).toBe("O período máximo é de 1 ano");
  expect(marked()).toEqual(["Data inicial", "Data final"]);
  await field("Data inicial", "2026-11-01");
  await waitFor(() => expect(marked()).toEqual([]));
  expect(screen.getByText(/Serraria/)).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Tentar novamente" })).toBeNull();
});

/** Dia na fábrica, R1-05: o filtro que não acha compra diz isso, como o Histórico de vendas. */
test("o histórico filtrado sem resultado diz que nenhuma compra foi encontrada", async () => {
  const api = vi.fn(async (path: string) =>
    path.includes("supplier=xyz") ? { items: [], next: null } : refusing(path),
  );
  renderWithPlant(<PurchasesPage />, { api });
  expect(await screen.findByText(/Serraria/)).toBeTruthy();
  expect(screen.queryByText("Nenhuma compra encontrada.")).toBeNull();
  await field("Pesquisar fornecedor", "xyz");
  expect(await screen.findByText("Nenhuma compra encontrada.")).toBeTruthy();
  expect(screen.queryByText(/Serraria/)).toBeNull();
});

test("a compra aberta por um link que não existe avisa, e o resto de Compras fica de pé", async () => {
  const api = vi.fn(async (path: string) => refusing(path));
  const view = renderWithPlant(<PurchasesPage purchaseId="zzz" />, { api, actions: ["purchases.write"] });
  expect((await screen.findByRole("alert")).textContent).toBe("Dados inválidos.");
  expect(screen.getByRole("button", { name: "Registrar compra" })).toBeTruthy();
  view.unmount();
  const missing = renderWithPlant(<PurchasesPage purchaseId="00000000-0000-0000-0000-000000000000" />, { api });
  expect(await screen.findByText("Compra não encontrada.")).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Ver todas as compras" }));
  expect(missing.navigate).toHaveBeenCalledWith({ page: "purchases" });
  missing.rerender(<PurchasesPage />);
  expect(await screen.findByText(/Serraria/)).toBeTruthy();
  expect(screen.queryByText("Compra não encontrada.")).toBeNull();
});

test("as compras e o resumo mostram a quantidade com vírgula e a unidade do material", async () => {
  const api = vi.fn(async (path: string) => {
    if (path === "purchases/materials") return [material];
    if (path.startsWith("purchases/summary")) return { quantity: "1234.5", amount: null, last: null, average: null };
    return { items: [{ ...purchase("p1", "Serraria"), quantity: "10.5" }], next: null };
  });
  renderWithPlant(<PurchasesPage />, { api });
  expect(await screen.findByRole("row", { name: /Serraria Placa 10,5 PL/ })).toBeTruthy();
  await field("Material", "mdf");
  expect(await screen.findByText("Quantidade: 1.234,5 PL")).toBeTruthy();
});

test("compra de valor total R$ 0,00 é recusada antes de enviar, com o campo marcado; R$ 0,01 grava", async () => {
  const puts: unknown[] = [];
  const api = vi.fn(async (path: string, method?: string, body?: unknown) => {
    if (method === "PUT") return void puts.push(body);
    return path === "purchases/materials" ? [material] : { items: [], next: null };
  });
  renderWithPlant(<PurchasesPage />, { api, actions: ["purchases.write"] });
  await field("Matéria-prima", "mdf|un");
  await field("Fornecedor", "Serraria");
  await field("Data da compra", "2026-11-27");
  await field("Quantidade comprada", "10");
  const amount = () => screen.getByLabelText("Valor total (R$)");
  for (const zero of ["0", "0,00"]) {
    await field("Valor total (R$)", zero);
    fireEvent.click(screen.getByRole("button", { name: "Registrar compra" }));
    const refusal = await screen.findByText("Valor total (R$): informe um valor a partir de 0,01.");
    // A recusa fica logo abaixo do campo e é lida com ele.
    expect(refusal.className).toBe("field-error");
    expect(amount().getAttribute("aria-describedby")).toBe(refusal.id);
    expect(amount().getAttribute("aria-invalid")).toBe("true");
  }
  // A quantidade zero é recusada pelo nome dela, e só ela fica marcada.
  await field("Quantidade comprada", "0");
  await field("Valor total (R$)", "10");
  fireEvent.click(screen.getByRole("button", { name: "Registrar compra" }));
  expect(await screen.findByText("Quantidade comprada: informe uma quantidade a partir de 0,01.")).toBeTruthy();
  expect(screen.getByLabelText("Quantidade comprada").getAttribute("aria-invalid")).toBe("true");
  expect(amount().getAttribute("aria-invalid")).toBe("false");
  expect(puts).toEqual([]);
  await field("Quantidade comprada", "10");
  await field("Valor total (R$)", "0,01");
  expect(amount().getAttribute("aria-invalid")).toBe("false");
  fireEvent.click(screen.getByRole("button", { name: "Registrar compra" }));
  expect((await screen.findByText("Registro confirmado.")).closest("p")?.className).toBe("");
  expect(puts).toEqual([expect.objectContaining({ amount: "0.01" })]);
});

/** Estorna a primeira compra ainda válida da lista. */
function reverseFirst() {
  fireEvent.click(screen.getAllByRole("button", { name: "Estornar" })[0]);
  fireEvent.click(screen.getByRole("button", { name: "Estornar compra" }));
}

test("o estorno recusado diz o motivo do servidor; sem resposta, pede para tentar de novo", async () => {
  const failures: Error[] = [new ApiError(409, "Não dá para estornar 10 PL."), new ApiError(403), new Error("rede")];
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") throw failures.shift();
    if (path === "purchases/materials") return [material];
    // Sem os valores, a janela fala só do estoque.
    return { items: [{ ...purchase("c1", "Serraria"), amount: null }], next: null };
  });
  renderWithPlant(<PurchasesPage />, { api, actions: ["purchases.write"] });
  fireEvent.click(await screen.findByRole("button", { name: "Estornar" }));
  expect(screen.getByText("Serraria, 27/11/2026. Estornar tira 10 PL de Placa do estoque.")).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Manter compra" }));
  for (const text of [
    "Estorno recusado. Não dá para estornar 10 PL.",
    "Estorno recusado. Confira o saldo e a permissão.",
    "O estorno não foi confirmado. Tente de novo.",
  ]) {
    await waitFor(() =>
      expect(screen.getByRole<HTMLButtonElement>("button", { name: "Estornar" }).disabled).toBe(false),
    );
    reverseFirst();
    expect((await screen.findByText(text)).closest("p")?.className).toBe("field-refusal");
  }
});

test("a situação filtra a lista no servidor, e o filtro sem resultado oferece limpar", async () => {
  const api = vi.fn(async (path: string) => {
    if (path === "purchases/materials") return [material];
    return { items: path === "purchases" ? [purchase("p1", "Serraria")] : [], next: null };
  });
  renderWithPlant(<PurchasesPage />, { api });
  await screen.findByRole("row", { name: /Serraria/ });
  await field("Situação", "valid");
  await waitFor(() => expect(api).toHaveBeenCalledWith("purchases?state=valid", "GET", undefined, expect.anything()));
  await field("Situação", "reversed");
  expect(await screen.findByText("Nenhuma compra encontrada.")).toBeTruthy();
  expect(api).toHaveBeenCalledWith("purchases?state=reversed", "GET", undefined, expect.anything());
  await field("Pesquisar fornecedor", "xyz");
  fireEvent.click(screen.getByRole("button", { name: "Limpar filtros" }));
  expect(await screen.findByRole("row", { name: /Serraria/ })).toBeTruthy();
  expect(screen.getByLabelText<HTMLInputElement>("Pesquisar fornecedor").value).toBe("");
  expect(screen.getByLabelText<HTMLSelectElement>("Situação").value).toBe("");
  expect(screen.queryByRole("button", { name: "Limpar filtros" })).toBeNull();
});

test("sem nenhuma compra, a tela diz por onde a primeira entra a quem pode registrar", async () => {
  const api = vi.fn(async (path: string) => (path === "purchases/materials" ? [material] : { items: [], next: null }));
  const view = renderWithPlant(<PurchasesPage />, { api, actions: ["purchases.write"] });
  expect(await screen.findByText("Nenhuma compra registrada. A primeira entra pelo formulário acima.")).toBeTruthy();
  expect(screen.queryByRole("table")).toBeNull();
  view.unmount();
  renderWithPlant(<PurchasesPage />, { api });
  expect(await screen.findByText("Nenhuma compra registrada.")).toBeTruthy();
});

test("a falha diz qual parte não carregou, e o registro continua na tela quando só o histórico falha", async () => {
  const down = new Set(["purchases/materials", "purchases"]);
  const api = vi.fn(async (path: string) => {
    if (down.delete(path)) throw new Error("rede");
    return path === "purchases/materials" ? [material] : { items: [purchase("p1", "Serraria")], next: null };
  });
  renderWithPlant(<PurchasesPage />, { api, actions: ["purchases.write"] });
  expect(await screen.findByText("Não foi possível carregar as matérias-primas.")).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Tentar novamente" }));
  expect(await screen.findByText("Não foi possível carregar o histórico de compras.")).toBeTruthy();
  expect(screen.getByRole("button", { name: "Registrar compra" })).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Tentar novamente" }));
  expect(await screen.findByRole("row", { name: /Serraria/ })).toBeTruthy();
});

test("o estorno de compra confirma mesmo depois de o formulário sair da tela", async () => {
  const row = { ...purchase("c1", "Serraria"), reversed: false };
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") return void (row.reversed = true);
    if (path === "purchases/materials") return [material];
    return { items: [{ ...row }], next: null };
  });
  renderWithPlant(<PurchasesPage />, { api, actions: ["purchases.write"] });
  fireEvent.click(await screen.findByRole("button", { name: "Estornar" }));
  // A janela diz o efeito e abre com o foco em desistir: um Enter distraído não estorna.
  const dialog = within(screen.getByRole("dialog", { name: "Estornar compra?" }));
  expect(
    dialog.getByText("Serraria, 27/11/2026. Estornar tira 10 PL de Placa do estoque e R$ 140,00 das compras."),
  ).toBeTruthy();
  const keep = dialog.getByRole("button", { name: "Manter compra" });
  expect(document.activeElement).toBe(keep);
  fireEvent.click(keep);
  expect(screen.queryByRole("dialog")).toBeNull();
  expect(api).not.toHaveBeenCalledWith("purchases/c1/reversal", "PUT");
  reverseFirst();
  const row1 = await screen.findByRole("row", { name: /Serraria.*Estornada/ });
  expect(row1.hasAttribute("data-void")).toBe(true);
  expect(api).toHaveBeenCalledWith("purchases/c1/reversal", "PUT");
  expect(screen.queryByRole("button", { name: "Estornar" })).toBeNull();
  expect(screen.getByText("Compra de Serraria estornada.")).toBeTruthy();
});

test("só a confirmação da última ação fica na tela: a compra registrada e cada estorno tiram a anterior", async () => {
  const rows = [
    { ...purchase("c1", "Serraria"), reversed: false },
    { ...purchase("c2", "Madeireira"), reversed: false },
  ];
  const api = vi.fn(async (path: string, method?: string) => {
    const reversed = rows.find((row) => path === "purchases/" + row.id + "/reversal");
    if (reversed) reversed.reversed = true;
    if (method === "PUT") return {};
    if (path === "purchases/materials") return [material];
    return { items: rows.map((row) => ({ ...row })), next: null };
  });
  renderWithPlant(<PurchasesPage />, { api, actions: ["purchases.write"] });
  await field("Matéria-prima", "mdf|un");
  await field("Fornecedor", "Serraria");
  await field("Data da compra", "2026-11-27");
  await field("Quantidade comprada", "10");
  await field("Valor total (R$)", "140");
  fireEvent.click(screen.getByRole("button", { name: "Registrar compra" }));
  expect(await screen.findAllByText("Registro confirmado.")).toHaveLength(1);
  for (const supplier of ["Serraria", "Madeireira"]) {
    reverseFirst();
    expect(await screen.findByRole("row", { name: new RegExp(supplier + ".*Estornada") })).toBeTruthy();
    expect(screen.queryByText("Registro confirmado.")).toBeNull();
    expect(screen.getAllByText(/^Compra de .* estornada\.$/).map((p) => p.textContent)).toEqual([
      "Compra de " + supplier + " estornada.",
    ]);
  }
});

test("a data da compra começa em hoje, no calendário da fábrica, e volta a hoje depois de cada compra", async () => {
  const puts: unknown[] = [];
  const api = vi.fn(async (path: string, method?: string, body?: unknown) => {
    if (method === "PUT") return void puts.push(body);
    return path === "purchases/materials" ? [material] : { items: [], next: null };
  });
  renderWithPlant(<PurchasesPage />, { api, actions: ["purchases.write"], timeZone: DEFAULT_TIME_ZONE });
  const today = todayIn(DEFAULT_TIME_ZONE);
  const date = async () => (await screen.findByLabelText<HTMLInputElement>("Data da compra", { exact: true })).value;
  expect(await date()).toBe(today);
  await field("Matéria-prima", "mdf|un");
  await field("Fornecedor", "Serraria");
  await field("Quantidade comprada", "10");
  await field("Valor total (R$)", "140");
  fireEvent.click(screen.getByRole("button", { name: "Registrar compra" }));
  await screen.findByText("Registro confirmado.");
  expect(puts).toEqual([expect.objectContaining({ date: today })]);
  expect(await date()).toBe(today);
});

test("a data da compra vazia ou futura diz o porquê e marca o campo, sem a bolha do navegador", async () => {
  const api = vi.fn(async (path: string) => (path === "purchases/materials" ? [material] : { items: [], next: null }));
  renderWithPlant(<PurchasesPage />, { api, actions: ["purchases.write"] });
  await field("Matéria-prima", "mdf|un");
  await field("Fornecedor", "Serraria");
  await field("Quantidade comprada", "10");
  await field("Valor total (R$)", "140");
  const date = await screen.findByLabelText<HTMLInputElement>("Data da compra", { exact: true });
  const attempt = async (value: string, text: string) => {
    fireEvent.change(date, { target: { value } });
    // O clique passa pela validação do navegador, que barra a data vazia ou fora da faixa: a recusa sai da tela (Terceiro dia, Q1-08).
    fireEvent.click(screen.getByRole("button", { name: "Registrar compra" }));
    expect(await screen.findByText(text)).toBeTruthy();
    expect(date.getAttribute("aria-invalid")).toBe("true");
  };
  await attempt("", "Data da compra: informe uma data.");
  await attempt("2099-01-01", "Data da compra: informe uma data até " + formatDate(todayIn(DEFAULT_TIME_ZONE)) + ".");
  expect(api).not.toHaveBeenCalledWith(expect.anything(), "PUT", expect.anything());
});

test("o fornecedor acima de 160 caracteres não é cortado em silêncio: a tela diz o limite e marca o campo", async () => {
  const puts: unknown[] = [];
  const api = vi.fn(async (path: string, method?: string, body?: unknown) => {
    if (method === "PUT") return void puts.push(body);
    return path === "purchases/materials" ? [material] : { items: [], next: null };
  });
  renderWithPlant(<PurchasesPage />, { api, actions: ["purchases.write"] });
  const supplier = await screen.findByLabelText<HTMLInputElement>("Fornecedor", { exact: true });
  // Sem o maxlength do navegador, o texto colado chega inteiro e a recusa diz o limite.
  expect(supplier.getAttribute("maxlength")).toBeNull();
  await field("Matéria-prima", "mdf|un");
  await field("Fornecedor", "A".repeat(166));
  await field("Quantidade comprada", "10");
  await field("Valor total (R$)", "140");
  fireEvent.click(screen.getByRole("button", { name: "Registrar compra" }));
  expect(await screen.findByText("Fornecedor: até 160 caracteres; o texto tem 166.")).toBeTruthy();
  expect(supplier.getAttribute("aria-invalid")).toBe("true");
  expect(supplier.value).toHaveLength(166);
  expect(puts).toEqual([]);
  await field("Fornecedor", "A".repeat(160));
  fireEvent.click(screen.getByRole("button", { name: "Registrar compra" }));
  await screen.findByText("Registro confirmado.");
  expect(puts).toEqual([expect.objectContaining({ supplier: "A".repeat(160) })]);
});

/** Achado 18 do manual: quem registrou a compra aparece no histórico; para quem não vê os nomes, a coluna some. */
test("o histórico de compras diz quem registrou cada uma", async () => {
  const shown = async (rows: object[]) => {
    const api = vi.fn(async (path: string) =>
      path === "purchases/materials" ? [material] : { items: rows, next: null },
    );
    renderWithPlant(<PurchasesPage />, { api });
    const table = await screen.findByRole("table", { name: "Histórico de compras" });
    const texts = within(table)
      .getAllByRole("row")
      .map((row) => row.textContent);
    cleanup();
    return texts;
  };
  const bought = { ...purchase("p1", "Serraria"), actorName: "Compradora" };
  const named = await shown([bought, { ...purchase("p2", "Metal"), actorName: null }]);
  expect(named[0]).toContain("Registrada por");
  expect(named[1]).toContain("Compradora");
  expect(named[2]).toContain("—");
  expect((await shown([purchase("p1", "Serraria")]))[0]).not.toContain("Registrada por");
});
