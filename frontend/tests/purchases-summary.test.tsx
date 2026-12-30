import React from "react";
import { act, cleanup, fireEvent, screen, waitFor } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { PurchasesPage } from "../packages/purchasing/src";
import { MaterialPrice } from "../packages/purchasing/src/components/MaterialPrice";
import { renderWithPlant } from "./support/renderWithPlant";
import { field } from "./support/field";
import { settled } from "./support/settled";

afterEach(cleanup);

const material = { id: "mdf", name: "Placa", unitId: "un", unitCode: "PL", canReceive: true };
const bought = { unitPrice: "14.00", source: "purchase", date: "2026-12-05", supplier: "Tintas Silva" };

/** O resumo traz o preço em uso que [priceInUse] lê na hora; um PUT do preço responde [put] ou lança o erro. */
function api(priceInUse: () => unknown = () => bought, put: (body: unknown) => unknown = () => ({})) {
  return vi.fn(async (path: string, method?: string, body?: unknown) => {
    if (method === "PUT") return put(body);
    if (path === "purchases/materials") return [material];
    if (path.startsWith("purchases/summary"))
      return { quantity: "10", amount: "240", last: "14", average: "12.5", priceInUse: priceInUse() };
    return { items: [], next: null };
  });
}

const summaries = (fn: ReturnType<typeof api>) =>
  fn.mock.calls.map(([path]) => path).filter((path) => path.startsWith("purchases/summary"));
const histories = (fn: ReturnType<typeof api>) =>
  fn.mock.calls.map(([path]) => path).filter((path) => path.startsWith("purchases?"));
const input = (label: string) => screen.getByLabelText(label, { exact: true }) as HTMLInputElement;
const SHOWN =
  "Fornecedor, data e preço do preço em uso; a lista mostra todas as compras até você mudar um desses campos.";

test("ao escolher o material, os filtros mostram o fornecedor, a data e o preço em uso, e a lista continua completa", async () => {
  const fn = api();
  renderWithPlant(<PurchasesPage />, { api: fn });
  await field("Material", "mdf");
  expect(((await screen.findByLabelText("Preço em uso (R$ por PL)")) as HTMLInputElement).value).toBe("14,00");
  expect(input("Preço em uso (R$ por PL)").readOnly).toBe(true);
  expect(input("Pesquisar fornecedor").value).toBe("Tintas Silva");
  expect(input("Data inicial").value).toBe("2026-12-05");
  expect(input("Data final").value).toBe("");
  expect(screen.getByText(SHOWN)).toBeTruthy();
  expect(histories(fn).at(-1)).toBe("purchases?materialId=mdf");
  expect(summaries(fn).at(-1)).toBe("purchases/summary?materialId=mdf&supplier=");
  await settled();
});

test("no preço digitado, a data é a da alteração e o fornecedor fica vazio", async () => {
  const typed = { unitPrice: "117.10", source: "typed", date: "2026-12-10", supplier: null };
  renderWithPlant(<PurchasesPage />, { api: api(() => typed) });
  await field("Material", "mdf");
  expect(((await screen.findByLabelText("Preço em uso (R$ por PL)")) as HTMLInputElement).value).toBe("117,10");
  expect(input("Pesquisar fornecedor").value).toBe("");
  expect(input("Data inicial").value).toBe("2026-12-10");
  await settled();
});

test("mudar um desses campos tira o que o sistema pôs e filtra só pelo que foi digitado", async () => {
  const fn = api();
  renderWithPlant(<PurchasesPage />, { api: fn });
  await field("Material", "mdf");
  await screen.findByLabelText("Preço em uso (R$ por PL)");
  await field("Pesquisar fornecedor", "Casa");
  expect(input("Pesquisar fornecedor").value).toBe("Casa");
  expect(input("Data inicial").value).toBe("");
  expect(screen.queryByText(SHOWN)).toBeNull();
  expect(input("Preço em uso (R$ por PL)").value).toBe("14,00");
  await waitFor(() => expect(histories(fn)).toContain("purchases?materialId=mdf&supplier=Casa"));
  expect(histories(fn).filter((path) => path.includes("from="))).toEqual([]);
  // Apagar o que digitou não traz de volta o que o sistema pôs: a pessoa continua no comando dos filtros.
  await field("Pesquisar fornecedor", "");
  expect(input("Pesquisar fornecedor").value).toBe("");
  await settled();
});

test("digitar no fim do fornecedor posto pelo sistema filtra só pelo que foi digitado; apagar o fim limpa o campo", async () => {
  const fn = api();
  renderWithPlant(<PurchasesPage />, { api: fn });
  await field("Material", "mdf");
  await screen.findByLabelText("Preço em uso (R$ por PL)");
  // O clique no fim do campo e a digitação de " Beta" chegam como o nome do sistema seguido do que foi digitado.
  await field("Pesquisar fornecedor", "Tintas Silva Beta");
  expect(input("Pesquisar fornecedor").value).toBe("Beta");
  await waitFor(() => expect(histories(fn)).toContain("purchases?materialId=mdf&supplier=Beta"));
  cleanup();
  renderWithPlant(<PurchasesPage />, { api: fn });
  await field("Material", "mdf");
  await screen.findByLabelText("Preço em uso (R$ por PL)");
  await field("Pesquisar fornecedor", "Tintas Silv");
  expect(input("Pesquisar fornecedor").value).toBe("");
  expect(input("Data inicial").value).toBe("");
  expect(screen.queryByText(SHOWN)).toBeNull();
  await settled();
});

test("mudar um filtro não tira o resumo nem o preço da tela enquanto o resumo novo é lido", async () => {
  let answer: (value: unknown) => void = () => {};
  const fn = vi.fn(async (path: string) => {
    if (path === "purchases/materials") return [material];
    if (path === "purchases/summary?materialId=mdf&supplier=")
      return { quantity: "10", amount: "240", last: "14", average: "12.5", priceInUse: bought };
    if (path.startsWith("purchases/summary")) return new Promise((resolve) => (answer = resolve));
    return { items: [], next: null };
  });
  renderWithPlant(<PurchasesPage />, { api: fn, actions: ["purchases.write"] });
  await field("Material", "mdf");
  await screen.findByLabelText("Preço em uso (R$ por PL)");
  await field("Data final", "2026-12-31");
  await waitFor(() =>
    expect(fn.mock.calls.map(([path]) => path)).toContain(
      "purchases/summary?materialId=mdf&supplier=&until=2026-12-31",
    ),
  );
  expect(input("Preço em uso (R$ por PL)").value).toBe("14,00");
  expect(screen.getByText(/Quantidade: 10 PL/)).toBeTruthy();
  expect(screen.getByText("Alterar preço")).toBeTruthy();
  await act(async () => answer({ quantity: "4", amount: "56", last: "14", average: "14", priceInUse: bought }));
  expect(screen.getByText(/Quantidade: 4 PL/)).toBeTruthy();
  await settled();
});

test("sem preço em uso nenhum campo é preenchido e o preço em uso não aparece", async () => {
  renderWithPlant(<PurchasesPage />, { api: api(() => null) });
  await field("Material", "mdf");
  await screen.findByText("Preço em uso: sem preço");
  expect(input("Pesquisar fornecedor").value).toBe("");
  expect(input("Data inicial").value).toBe("");
  expect(screen.queryByLabelText("Preço em uso (R$ por PL)")).toBeNull();
  expect(screen.queryByText(SHOWN)).toBeNull();
  await settled();
});

test("Alterar preço abre com o preço em uso no campo", async () => {
  renderWithPlant(<PurchasesPage />, { api: api(), actions: ["purchases.write"] });
  await field("Material", "mdf");
  fireEvent.click(await screen.findByText("Alterar preço"));
  expect(input("Preço por unidade (R$ por PL)").value).toBe("14,00");
  await settled();
});

test("cada compra da lista mostra o preço por unidade ao lado do valor total", async () => {
  const row = { id: "c1", materialId: "mdf", date: "2026-12-05", supplier: "Tintas Silva", quantity: "10" };
  const fn = vi.fn(async (path: string) => {
    if (path === "purchases/materials") return [material];
    return { items: [{ ...row, amount: "1171.00", unitPrice: "117.10", reversed: false }], next: null };
  });
  renderWithPlant(<PurchasesPage />, { api: fn });
  expect(
    await screen.findByRole("row", { name: /05\/12\/2026 Tintas Silva Placa 10 PL R\$\s117,10 R\$\s1\.171,00 Válida/ }),
  ).toBeTruthy();
  expect(screen.getAllByRole("columnheader").map((th) => th.textContent)).toEqual([
    "Data",
    "Fornecedor",
    "Material",
    "Quantidade",
    "Preço por unidade",
    "Total",
    "Situação",
  ]);
});

test("o resumo de compras espera a digitação do fornecedor, como a lista", async () => {
  const fn = api();
  renderWithPlant(<PurchasesPage />, { api: fn });
  await field("Material", "mdf");
  await field("Pesquisar fornecedor", " S");
  await field("Pesquisar fornecedor", " Se");
  await field("Pesquisar fornecedor", " Serr ");
  await waitFor(() => expect(summaries(fn)).toContain("purchases/summary?materialId=mdf&supplier=Serr"));
  expect(summaries(fn).filter((path) => !path.endsWith("supplier=") && !path.endsWith("supplier=Serr"))).toEqual([]);
  await settled();
});

test("o resumo de compras mostra último preço e custo médio em reais", async () => {
  renderWithPlant(<PurchasesPage />, { api: api() });
  await field("Material", "mdf");
  expect(await screen.findByText("Último preço: R$ 14,00 · Custo médio: R$ 12,50", { exact: false })).toBeTruthy();
  await settled();
});

test("o resumo mostra o preço em uso com a origem; sem o campo de preços, não mostra preço nenhum", async () => {
  const view = renderWithPlant(<PurchasesPage />, { api: api() });
  await field("Material", "mdf");
  expect(await screen.findByText("Preço em uso: R$ 14,00 por PL · compra de 05/12/2026")).toBeTruthy();
  expect(screen.queryByText("Alterar preço")).toBeNull();
  view.unmount();
  const hidden = vi.fn(async (path: string) => {
    if (path === "purchases/materials") return [material];
    if (path.startsWith("purchases/summary"))
      return { quantity: "10", amount: null, last: null, average: null, priceInUse: null };
    return { items: [], next: null };
  });
  renderWithPlant(<PurchasesPage />, { api: hidden });
  await field("Material", "mdf");
  await screen.findByText("Quantidade: 10 PL");
  expect(screen.queryByText(/Preço em uso/)).toBeNull();
  await settled();
});

test("Alterar preço grava o preço digitado em reais e relê o preço em uso", async () => {
  let current: unknown = null;
  const fn = api(
    () => current,
    () => (current = { unitPrice: "12.50", source: "typed", date: "2026-12-07" }),
  );
  renderWithPlant(<PurchasesPage />, { api: fn, actions: ["purchases.write"] });
  await field("Material", "mdf");
  expect(await screen.findByText("Preço em uso: sem preço")).toBeTruthy();
  fireEvent.click(screen.getByText("Alterar preço"));
  fireEvent.click(screen.getByRole("button", { name: "Salvar preço" }));
  expect((await screen.findByRole("alert")).textContent).toBe("Informe o preço por unidade.");
  // Terceiro dia, T1-10: a recusa marca o campo, como as outras recusas de Compras.
  const price = () => screen.getByLabelText("Preço por unidade (R$ por PL)").getAttribute("aria-invalid");
  expect(price()).toBe("true");
  await field("Preço por unidade (R$ por PL)", "12,5");
  fireEvent.click(screen.getByRole("button", { name: "Salvar preço" }));
  expect(await screen.findByText("Preço salvo.")).toBeTruthy();
  expect(price()).toBe("false");
  expect(fn).toHaveBeenCalledWith("purchases/prices/mdf", "PUT", { unitId: "un", unitPrice: "12.5" });
  expect(await screen.findByText("Preço em uso: R$ 12,50 por PL · digitado em 07/12/2026")).toBeTruthy();
  await settled();
});

test("o produto intermediário com ficha publicada tem o custo calculado: Compras não mostra preço em uso nem oferece alterar", async () => {
  const calculated = { unitPrice: null, source: "calculated", date: null };
  renderWithPlant(<PurchasesPage />, { api: api(() => calculated), actions: ["purchases.write"] });
  await field("Material", "mdf");
  expect(
    await screen.findByText("Preço em uso: custo calculado pela ficha publicada do produto intermediário"),
  ).toBeTruthy();
  expect(screen.queryByText("Alterar preço")).toBeNull();
  await settled();
});

test("se a compra do mesmo dia continua valendo, Alterar preço diz isso em vez de só confirmar", async () => {
  // O servidor devolve o preço em uso depois de gravar: a compra do dia, a mesma que o resumo relê.
  const sameDay = { unitPrice: "13.00", source: "purchase", date: "2026-12-07" };
  renderWithPlant(<PurchasesPage />, {
    api: api(
      () => sameDay,
      () => sameDay,
    ),
    actions: ["purchases.write"],
  });
  await field("Material", "mdf");
  fireEvent.click(await screen.findByText("Alterar preço"));
  await field("Preço por unidade (R$ por PL)", "11");
  fireEvent.click(screen.getByRole("button", { name: "Salvar preço" }));
  expect(await screen.findByText("Preço salvo, mas a compra de 07/12/2026 continua valendo.")).toBeTruthy();
  await settled();
});

test("o aviso de que a compra continua valendo some quando o preço em uso muda, como depois do estorno dela", async () => {
  const sameDay = { unitPrice: "13.00", source: "purchase", date: "2026-12-07" } as const;
  const price = (current: React.ComponentProps<typeof MaterialPrice>["price"]) => (
    <MaterialPrice materialId="mdf" unitId="un" unit="PL" price={current} saved={() => {}} />
  );
  const view = renderWithPlant(price(sameDay), { api: api(undefined, () => sameDay), actions: ["purchases.write"] });
  fireEvent.click(screen.getByText("Alterar preço"));
  await field("Preço por unidade (R$ por PL)", "32");
  fireEvent.click(screen.getByRole("button", { name: "Salvar preço" }));
  expect(await screen.findByText("Preço salvo, mas a compra de 07/12/2026 continua valendo.")).toBeTruthy();
  view.rerender(price({ unitPrice: "32.00", source: "typed", date: "2026-12-11" }));
  expect(screen.getByText("Preço em uso: R$ 32,00 por PL · digitado em 11/12/2026")).toBeTruthy();
  expect(screen.queryByText(/continua valendo/)).toBeNull();
});

test("compra nova do mesmo preço unitário tira o aviso, e ele não volta sem ninguém salvar preço", async () => {
  const sameDay = { unitPrice: "30.00", source: "purchase", date: "2026-12-11" };
  const fn = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") return path.startsWith("purchases/prices/") ? sameDay : {};
    if (path === "purchases/materials") return [material];
    if (path.startsWith("purchases/summary"))
      return { quantity: "10", amount: "300", last: "30", average: "30", priceInUse: sameDay };
    return { items: [], next: null };
  });
  renderWithPlant(<PurchasesPage />, { api: fn, actions: ["purchases.write"] });
  await field("Material", "mdf");
  fireEvent.click(await screen.findByText("Alterar preço"));
  await field("Preço por unidade (R$ por PL)", "35,55");
  fireEvent.click(screen.getByRole("button", { name: "Salvar preço" }));
  expect(await screen.findByText("Preço salvo, mas a compra de 11/12/2026 continua valendo.")).toBeTruthy();
  await field("Matéria-prima", "mdf|un");
  await field("Fornecedor", "Serraria");
  await field("Data da compra", "2026-12-11");
  await field("Quantidade comprada", "5");
  await field("Valor total (R$)", "150");
  fireEvent.click(screen.getByRole("button", { name: "Registrar compra" }));
  expect(await screen.findByText("Registro confirmado.")).toBeTruthy();
  await waitFor(() => expect(summaries(fn)).toHaveLength(3));
  expect(await screen.findByText("Preço em uso: R$ 30,00 por PL · compra de 11/12/2026")).toBeTruthy();
  expect(screen.queryByText(/continua valendo/)).toBeNull();
  await settled();
});

test("Alterar preço mostra a recusa do servidor", async () => {
  const refusals = [new Error("Informe o preço por unidade em reais, com até duas casas decimais"), new Error("")];
  renderWithPlant(<PurchasesPage />, {
    api: api(undefined, () => {
      throw refusals.shift();
    }),
    actions: ["purchases.write"],
  });
  await field("Material", "mdf");
  fireEvent.click(await screen.findByText("Alterar preço"));
  await field("Preço por unidade (R$ por PL)", "1");
  fireEvent.click(screen.getByRole("button", { name: "Salvar preço" }));
  expect((await screen.findByRole("alert")).textContent).toBe(
    "Informe o preço por unidade em reais, com até duas casas decimais",
  );
  // O motivo fica sob o campo e é lido com ele.
  expect(input("Preço por unidade (R$ por PL)").getAttribute("aria-describedby")).toBe(screen.getByRole("alert").id);
  fireEvent.click(screen.getByRole("button", { name: "Salvar preço" }));
  await waitFor(() => expect(screen.getByRole("alert").textContent).toBe("Não foi possível salvar o preço."));
  await settled();
});
