import React from "react";
import { cleanup, act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { describe, expect, test, vi } from "vitest";
import { SalesPage } from "../packages/sales/src";
import { renderWithPlant } from "./support/renderWithPlant";
import type { Action } from "../packages/shared/src/session/PlantSession";
import { checkNotNull } from "./support/checkNotNull";
import { ApiError } from "../packages/shared/src/api/http";
import { DEFAULT_TIME_ZONE, formatDate, todayIn } from "../packages/shared/src/format/dates";
import { settled } from "./support/settled";

const seller: Action[] = ["sales.read", "sales.write"];
const shipper: Action[] = ["sales.read", "sales.write", "stock.write"];
const saleKey = "erp.entry." + JSON.stringify(["account", "plant", "sales.sale"]);

test("abre a expedição apontada pela Gestão quando uma venda tem duas saídas", async () => {
  const sale = {
    id: "sale",
    date: "2026-11-23",
    productId: "p",
    channel: "Loja",
    quantity: 10,
    total: "400",
    unitPrice: "40",
    shipped: 10,
    status: "shipped",
  };
  const dispatches = [
    { id: "first", date: "2026-11-24", quantity: 4, adjusted: 0, inspected: 0 },
    { id: "second", date: "2026-11-25", quantity: 6, adjusted: 2, inspected: 0 },
  ];
  const api = vi.fn(async (path: string) => {
    if (path === "sales") return { items: [sale], next: null };
    if (path === "sales/sale") return sale;
    if (path === "sales/products")
      return [{ productId: "p", name: "Vila", balance: { physical: 0, reserved: 0, available: 0 } }];
    return dispatches;
  });
  renderWithPlant(<SalesPage saleId="sale" dispatchId="second" />, { api });
  expect((await screen.findByRole("combobox", { name: "Expedição" })) as HTMLSelectElement).toHaveProperty(
    "value",
    "second",
  );
  expect(screen.getByText("6 expedidas · 2 estornadas · 0 inspecionadas")).toBeTruthy();
  // A remessa aparece pela data e pela quantidade, nunca pelo identificador interno.
  expect(
    within(screen.getByRole("combobox", { name: "Expedição" }))
      .getAllByRole("option")
      .map((option) => option.textContent),
  ).toEqual(["24/11/2026 · 4 unidades", "25/11/2026 · 6 unidades"]);
  fireEvent.change(screen.getByRole("combobox", { name: "Expedição" }), { target: { value: "first" } });
  expect(await screen.findByText("4 expedidas · 0 estornadas · 0 inspecionadas")).toBeTruthy();
});

test("registra uma venda e consulta o total no histórico", async () => {
  const balance = { opening: 0, produced: 30, sold: 0, available: 30 };
  const productId = crypto.randomUUID();
  let rows: object[] = [];
  const api = vi.fn(async (path: string, method?: string, data?: unknown) => {
    if (path === "sales/products") return [{ productId, name: "Vila", balance }];
    if (path === "sales/channels") return [{ id: "store", name: "Loja" }];
    if (path === "sales/channel-terms") return [];
    if (method === "PUT") {
      rows = [{ ...(data as object), id: "v1", total: "125.00" }];
      return rows[0];
    }
    return { items: rows, next: null };
  });
  renderWithPlant(<SalesPage />, { api, actions: seller });
  await screen.findByRole("option", { name: "Vila" });
  for (const [label, value] of [
    ["Produto", productId],
    ["Canal", "store"],
    ["Quantidade", "10"],
    ["Preço unitário (R$)", "12.50"],
    ["Data", "2026-11-27"],
  ]) {
    fireEvent.change(screen.getByLabelText(label, { exact: true }), { target: { value } });
  }
  fireEvent.click(screen.getByRole("button", { name: "Registrar venda" }));
  await waitFor(() => expect(rows).toHaveLength(1));
  expect(rows[0]).toMatchObject({ channel: "Loja", channelId: "store" });
  expect(await screen.findByRole("row", { name: /27\/11\/2026.* Vila Loja 10 R\$\s12,50 R\$\s125,00/ })).toBeTruthy();
});

test("leva a negociação a Vendas e reenvia a mesma intenção após perder a resposta e desabilitar o canal", async () => {
  const draft = {
    productId: "p",
    channelId: "site",
    channel: "Site próprio",
    unitPrice: "18.00",
    referencePrice: "20.00",
  };
  const calls: { path: string; body: unknown }[] = [];
  let active = true;
  const api = vi.fn(async (path: string, method?: string, body?: unknown) => {
    if (path === "sales/channels") return active ? [{ id: "site", name: "Site próprio" }] : [];
    if (path === "sales/products") return [{ productId: "p", name: "Kit", balance: { available: 3 } }];
    if (method === "PUT") {
      calls.push({ path, body });
      if (calls.length === 1) throw Error("Sem resposta");
      return {};
    }
    return path === "sales" ? { items: [], next: null } : [];
  });
  const mount = (initialDraft?: typeof draft) =>
    renderWithPlant(<SalesPage initialDraft={initialDraft} />, { api, actions: seller });
  const page = mount(draft);
  expect(((await screen.findByLabelText("Produto", { exact: true })) as HTMLSelectElement).value).toBe("p");
  expect((screen.getByLabelText("Canal", { exact: true }) as HTMLSelectElement).selectedOptions[0].textContent).toBe(
    "Site próprio",
  );
  expect((screen.getByLabelText("Preço unitário (R$)") as HTMLInputElement).value).toBe("18,00");
  expect(screen.getByText("Preço de referência por unidade R$ 20,00")).toBeTruthy();
  expect(calls).toHaveLength(0);
  fireEvent.change(screen.getByLabelText("Data", { exact: true }), { target: { value: "2026-11-27" } });
  fireEvent.change(screen.getByLabelText("Quantidade", { exact: true }), { target: { value: "1" } });
  fireEvent.click(screen.getByRole("button", { name: "Registrar venda" }));
  await screen.findByText(/Resultado pendente/);
  // O servidor grava a referência do canal; a tela não a envia (auditoria 1.7).
  const { referencePrice, ...sent } = draft;
  expect(referencePrice).toBe("20.00");
  expect(calls[0].body).toMatchObject({ ...sent, quantity: 1 });
  expect(calls[0].body).not.toHaveProperty("referencePrice");
  page.unmount();
  active = false;
  mount();
  fireEvent.click(await screen.findByRole("button", { name: "Reenviar registrar venda" }));
  await waitFor(() => expect(calls).toHaveLength(2));
  expect(calls[1]).toEqual(calls[0]);
  await waitFor(() => expect(sessionStorage.getItem(saleKey)).toBeNull());
  // O envio era de antes da recarga: confirmado, as listas não ficam com o item dele para o próximo lançamento.
  await screen.findByRole("button", { name: "Registrar venda" });
  for (const field of ["Produto", "Canal"])
    expect((screen.getByLabelText(field, { exact: true }) as HTMLSelectElement).value).toBe("");
});

test("reenvia venda textual legada mesmo quando o canal já não aparece e há outro rascunho", async () => {
  const id = crypto.randomUUID();
  const values = { productId: "p", channel: "Loja antiga", quantity: "2", unitPrice: "8.00", date: "2026-11-27" };
  sessionStorage.setItem(saleKey, JSON.stringify({ id, values }));
  const consumed = vi.fn();
  const api = vi.fn(async (path: string) => {
    if (path === "sales/products") return [{ productId: "p", name: "Kit", balance: { available: 3 } }];
    if (path === "sales/channels") return [{ id: "site", name: "Site" }];
    return path === "sales" ? { items: [], next: null } : [];
  });
  renderWithPlant(
    <SalesPage
      initialDraft={{ productId: "p", channelId: "site", channel: "Site", unitPrice: "15", referencePrice: "20" }}
      onDraftConsumed={consumed}
    />,
    { api, actions: seller },
  );
  fireEvent.click(await screen.findByRole("button", { name: "Reenviar registrar venda" }));
  await waitFor(() => expect(api).toHaveBeenCalledWith("sales/" + id, "PUT", { ...values, quantity: 2 }));
  expect(consumed).not.toHaveBeenCalled();
});

test.each(["Produto", "Canal"])("trocar %s remove o preço negociado e a referência da venda", async (field) => {
  const consumed = vi.fn();
  const api = vi.fn(async (path: string) => {
    if (path === "sales/products")
      return ["p", "b"].map((productId) => ({ productId, name: productId, balance: { available: 3 } }));
    if (path === "sales/channels")
      return [
        { id: "site", name: "Site" },
        { id: "ml", name: "Mercado Livre" },
      ];
    return path === "sales" ? { items: [], next: null } : [];
  });
  renderWithPlant(
    <SalesPage
      initialDraft={{ productId: "p", channelId: "site", channel: "Site", unitPrice: "15.00", referencePrice: "20.00" }}
      onDraftConsumed={consumed}
    />,
    { api, actions: seller },
  );
  const input = (await screen.findByLabelText(field, { exact: true })) as HTMLSelectElement;
  fireEvent.change(input, { target: { value: input.options[2].value } });
  expect((screen.getByLabelText("Preço unitário (R$)") as HTMLInputElement).value).toBe("");
  expect(screen.queryByText("Preço de referência por unidade R$ 20,00")).toBeNull();
  fireEvent.change(screen.getByLabelText("Preço unitário (R$)"), { target: { value: "17" } });
  fireEvent.change(screen.getByLabelText("Data", { exact: true }), { target: { value: "2026-11-27" } });
  fireEvent.change(screen.getByLabelText("Quantidade", { exact: true }), { target: { value: "1" } });
  fireEvent.click(screen.getByRole("button", { name: "Registrar venda" }));
  await waitFor(() =>
    expect(api).toHaveBeenCalledWith(
      expect.stringMatching(/^sales\//),
      "PUT",
      expect.objectContaining({ unitPrice: "17", channelId: field === "Canal" ? "ml" : "site" }),
    ),
  );
  expect((api.mock.calls as unknown[][]).find((call) => call[1] === "PUT")?.[2]).not.toHaveProperty("referencePrice");
  expect(consumed).toHaveBeenCalledOnce();
});

test("histórico segue acessível quando falha a consulta de canais e canal desativado não preenche venda nova", async () => {
  let failed = false;
  const api = vi.fn(async (path: string) => {
    if (path === "sales/products") return [{ productId: "p", name: "Kit", balance: { available: 3 } }];
    if (path === "sales/channels" && !failed) {
      failed = true;
      throw Error("Conexão");
    }
    return path === "sales" ? { items: [], next: null } : [];
  });
  renderWithPlant(
    <SalesPage
      initialDraft={{ productId: "p", channelId: "site", channel: "Site", unitPrice: "18.00", referencePrice: "20.00" }}
    />,
    { api, actions: seller },
  );
  expect(await screen.findByRole("heading", { name: "Histórico de vendas" })).toBeTruthy();
  fireEvent.click(await screen.findByRole("button", { name: "Tentar novamente" }));
  expect(await screen.findByText(/Habilite um canal/)).toBeTruthy();
  expect((screen.getByLabelText("Preço unitário (R$)") as HTMLInputElement).value).toBe("");
  expect(screen.queryByText(/Preço de referência por unidade/)).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Registrar venda" }));
  expect(
    api.mock.calls.some(
      (call) =>
        call[0].startsWith("sales/") && !["sales/products", "sales/channels", "sales/channel-terms"].includes(call[0]),
    ),
  ).toBe(false);
});

test("histórico anda para as vendas mais antigas e volta às mais recentes", async () => {
  const sale = (id: string, channel: string) => ({
    id,
    date: "2026-11-27",
    productId: "p",
    channel,
    quantity: 1,
    shipped: 0,
    status: "confirmed",
  });
  const api = vi.fn(async (path: string) => {
    if (path === "sales/products") return [{ productId: "p", name: "Vila", balance: { available: 1 } }];
    if (path === "sales?after=c1") return { items: [sale("old", "Feira")], next: null };
    return path === "sales" ? { items: [sale("new", "Loja")], next: "c1" } : [];
  });
  renderWithPlant(<SalesPage />, { api });
  expect(await screen.findByRole("button", { name: /Loja/ })).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Mais antigos" }));
  expect(await screen.findByRole("button", { name: /Feira/ })).toBeTruthy();
  expect(screen.queryByRole("button", { name: /Loja/ })).toBeNull();
  expect(screen.queryByRole("button", { name: "Mais antigos" })).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Mais recentes" }));
  expect(await screen.findByRole("button", { name: /Loja/ })).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Mais recentes" })).toBeNull();
});

test("seleciona a venda, expede e registra estorno e inspeção independentes", async () => {
  const row = {
    id: "sale",
    productId: "p",
    date: "2026-11-23",
    quantity: 10,
    unitPrice: "40.00",
    total: "400.00",
    channel: "Loja",
    status: "confirmed",
    shipped: 0,
    adjusted: 0,
    inspected: 0,
  };
  const shipping = { id: "ship", date: "2026-11-24", quantity: 10, adjusted: 0, inspected: 0, inspections: [] };
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") {
      if (path.includes("adjustments")) shipping.adjusted = 10;
      else if (path.includes("inspections")) shipping.inspected = 10;
      else {
        row.shipped = 10;
        row.status = "shipped";
      }
      return row;
    }
    if (path === "sales/products")
      return [{ productId: "p", name: "Kit", balance: { physical: 30, reserved: 10, available: 20 } }];
    if (path === "sales") return { items: [row], next: null };
    if (path === "sales/sale") return row;
    return row.shipped ? [shipping] : [];
  });
  renderWithPlant(<SalesPage saleId="sale" />, { api, actions: shipper });
  async function enter(values: Record<string, string>, button: string) {
    for (const [label, value] of Object.entries(values))
      fireEvent.change(await screen.findByLabelText(label, { exact: true }), { target: { value } });
    fireEvent.click(await screen.findByRole("button", { name: button, hidden: true }));
    await settled();
  }
  await enter({ "Data da expedição": "2026-11-24", "Unidades a expedir": "10" }, "Registrar expedição");
  // Revalidação R2CN01: a venda toda expedida tira o formulário, e a confirmação fica no lugar dele.
  await waitFor(() => expect(screen.queryByLabelText("Unidades a expedir")).toBeNull());
  expect(screen.getByText("Registro confirmado.")).toBeTruthy();
  // Dia na fábrica, A1-36: a inspeção física cabe nos kits estornados.
  await enter(
    { "Data do estorno": "2026-11-26", "Unidades estornadas": "10", "Motivo do estorno": "Ajuste" },
    "Reconhecer estorno",
  );
  await screen.findByText(/10 estornadas/);
  await enter(
    { "Data da inspeção": "2026-11-27", Aproveitáveis: "8", Avariadas: "2", "Motivo da inspeção": "Devolução" },
    "Registrar inspeção",
  );
  await waitFor(() =>
    expect(api).toHaveBeenCalledWith(expect.stringContaining("sales/sale/dispatches/ship/inspections/"), "PUT", {
      date: "2026-11-27",
      good: 8,
      damaged: 2,
      reason: "Devolução",
    }),
  );
  await waitFor(() => expect(screen.queryByLabelText("Aproveitáveis")).toBeNull());
  // Dia na fábrica, R1-09: só a confirmação da última ação fica.
  expect(screen.getAllByText("Registro confirmado.")).toHaveLength(1);
  await settled();
});

/** Dia na fábrica, R1-09: na venda selecionada, como em Terceiros (A1-43), só a confirmação da última ação fica. */
test("o estorno e depois a expedição da venda deixam uma confirmação só, a da expedição", async () => {
  const row = {
    id: "sale",
    productId: "p",
    date: "2026-12-11",
    quantity: 8,
    unitPrice: "40.00",
    total: "320.00",
    channel: "Loja",
    status: "confirmed",
    shipped: 5,
    adjusted: 0,
    inspected: 0,
  };
  const shipping = { id: "ship", date: "2026-12-11", quantity: 5, adjusted: 0, inspected: 0, inspections: [] };
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") {
      if (path.includes("adjustments")) shipping.adjusted = 2;
      else Object.assign(row, { shipped: 8, status: "shipped" });
      return row;
    }
    if (path === "sales/products")
      return [{ productId: "p", name: "Kit", balance: { physical: 30, reserved: 3, available: 27 } }];
    if (path === "sales") return { items: [row], next: null };
    if (path === "sales/sale") return row;
    return path.endsWith("/dispatches") ? [shipping] : [];
  });
  renderWithPlant(<SalesPage saleId="sale" />, { api, actions: shipper });
  async function enter(values: Record<string, string>, button: string) {
    for (const [label, value] of Object.entries(values))
      fireEvent.change(await screen.findByLabelText(label, { exact: true }), { target: { value } });
    fireEvent.click(await screen.findByRole("button", { name: button, hidden: true }));
    await settled();
  }
  await enter(
    { "Data do estorno": "2026-12-11", "Unidades estornadas": "2", "Motivo do estorno": "Ajuste" },
    "Reconhecer estorno",
  );
  expect(await screen.findByText("Registro confirmado.")).toBeTruthy();
  await enter({ "Data da expedição": "2026-12-11", "Unidades a expedir": "3" }, "Registrar expedição");
  await waitFor(() => expect(screen.queryByLabelText("Unidades a expedir")).toBeNull());
  expect(screen.getAllByText("Registro confirmado.")).toHaveLength(1);
  expect(
    screen.getByRole("button", { name: "Reconhecer estorno", hidden: true }).closest("form")?.textContent,
  ).not.toContain("Registro confirmado.");
  await settled();
});

test("cancela uma reserva, recupera a leitura de expedições e explica o histórico legado", async () => {
  const row = {
    id: "c",
    date: "2026-11-23",
    productId: "p",
    channel: "Loja",
    channelId: "site",
    referencePrice: "12.00",
    quantity: 2,
    total: "20",
    unitPrice: "10",
    shipped: 0,
    status: "confirmed",
  };
  let fail = true;
  const api = vi.fn(async (path: string, method?: string) => {
    if (path === "sales/products")
      return [{ productId: "p", name: "Kit", balance: { opening: 5, physical: 5, reserved: 2, available: 3 } }];
    if (path === "sales/channels") return [{ id: "site", name: "Loja" }];
    const legacy = { ...row, id: "old", channel: "Balcão antigo", status: "legacy" };
    if (path === "sales") return { items: [row, legacy], next: null };
    if (path === "sales/c") return row;
    if (path === "sales/old") return legacy;
    if (path === "sales/channel-terms") return [];
    if (method === "PUT") {
      row.status = "cancelled";
      return row;
    }
    if (fail) {
      fail = false;
      throw Error("Offline");
    }
    return [];
  });
  renderWithPlant(<SalesPage />, { api, actions: seller });
  fireEvent.click(await screen.findByRole("button", { name: /, Loja$/ }));
  expect(
    await screen.findByText(/Preço de referência por unidade R\$ 12,00 · Preço final por unidade R\$ 10,00/),
  ).toBeTruthy();
  fireEvent.click(await screen.findByRole("button", { name: "Tentar novamente" }));
  fireEvent.change(await screen.findByLabelText("Data do cancelamento"), { target: { value: "2026-11-24" } });
  fireEvent.click(await screen.findByRole("button", { name: "Confirmar cancelamento", hidden: true }));
  fireEvent.click(await screen.findByRole("button", { name: "Manter venda" }));
  expect(api).not.toHaveBeenCalledWith("sales/c/cancellation", "PUT", expect.anything());
  fireEvent.click(screen.getByRole("button", { name: "Confirmar cancelamento", hidden: true }));
  const dialog = within(await screen.findByRole("dialog", { name: "Cancelar venda?" }));
  expect(dialog.getByText("A reserva de 2 unidades volta ao disponível. A venda cancelada não reabre.")).toBeTruthy();
  fireEvent.click(dialog.getByRole("button", { name: "Cancelar venda" }));
  expect(await screen.findByRole("heading", { name: /Cancelada/ })).toBeTruthy();
  // Revalidação R2CN01: o cancelamento tira o formulário e o "Cancelar venda", e a confirmação fica.
  expect(await screen.findByText("Registro confirmado.")).toBeTruthy();
  expect(screen.queryByText("Cancelar venda antes da expedição")).toBeNull();
  fireEvent.click(await screen.findByRole("button", { name: /Balcão antigo/ }));
  expect(await screen.findByText(/data de expedição não foi informada/)).toBeTruthy();
});

test("escolher produto e canal já traz o preço sugerido e calcula as taxas, e o preço continua editável", async () => {
  const productId = crypto.randomUUID();
  const sent: unknown[] = [];
  const api = vi.fn(async (path: string, method?: string, data?: unknown) => {
    if (path === "sales/products") return [{ productId, name: "Vila", balance: { available: 30 } }];
    if (path === "sales/channels")
      return [
        { id: "shopee", name: "Shopee" },
        { id: "site", name: "Site" },
      ];
    if (path === "sales/channel-terms")
      return [
        {
          productId,
          channels: [
            {
              id: "shopee",
              name: "Shopee",
              price: "28.00",
              rates: { commission: 2000, fixed: 400, payment: 0, tax: 1100 },
            },
            { id: "site", name: "Site", price: null, rates: null },
          ],
        },
      ];
    if (method === "PUT") return void sent.push(data);
    return path.startsWith("sales") ? { items: [], next: null } : [];
  });
  renderWithPlant(<SalesPage />, { api, actions: seller });
  await screen.findByRole("option", { name: "Vila" });
  const price = screen.getByLabelText("Preço unitário (R$)") as HTMLInputElement;
  fireEvent.change(screen.getByLabelText("Produto", { exact: true }), { target: { value: productId } });
  fireEvent.change(screen.getByLabelText("Canal", { exact: true }), { target: { value: "shopee" } });
  expect(price.value).toBe("28,00");
  expect(
    await screen.findByText(
      "Comissão 20,00%: R$ 5,60 · Pagamento 0,00%: R$ 0,00 · Imposto 11,00%: R$ 3,08 · Taxa fixa: R$ 4,00 · " +
        "Líquido por unidade: R$ 15,32",
    ),
  ).toBeTruthy();
  fireEvent.change(price, { target: { value: "30.5" } });
  expect(price.value).toBe("30,5");
  expect(await screen.findByText(/Líquido por unidade: R\$ 17,04/)).toBeTruthy();
  fireEvent.change(screen.getByLabelText("Canal", { exact: true }), { target: { value: "site" } });
  expect(price.value).toBe("");
  expect(screen.queryByText(/Líquido por unidade/)).toBeNull();
  fireEvent.change(screen.getByLabelText("Canal", { exact: true }), { target: { value: "shopee" } });
  fireEvent.change(screen.getByLabelText("Quantidade", { exact: true }), { target: { value: "2" } });
  fireEvent.change(screen.getByLabelText("Data", { exact: true }), { target: { value: "2026-11-27" } });
  fireEvent.click(screen.getByRole("button", { name: "Registrar venda" }));
  await waitFor(() => expect(sent).toHaveLength(1));
  expect(sent[0]).toMatchObject({ unitPrice: "28.00", channelId: "shopee" });
});

test("a busca recusada mostra o motivo do servidor junto do filtro, e o resto de Vendas fica de pé", async () => {
  const long = "x".repeat(101);
  const api = vi.fn(async (path: string) => {
    if (path === "sales/products") return [{ productId: "p", name: "Vila", balance: { available: 1 } }];
    if (path.startsWith("sales?q=")) throw new ApiError(400, "Busque com até 100 caracteres.");
    return path === "sales" ? { items: [], next: null } : [];
  });
  renderWithPlant(<SalesPage />, { api, actions: seller });
  const filter = await screen.findByLabelText("Filtrar por produto, canal ou data");
  fireEvent.change(filter, { target: { value: long } });
  expect((await screen.findByRole("alert")).textContent).toBe("Busque com até 100 caracteres.");
  expect(screen.getByLabelText<HTMLInputElement>("Filtrar por produto, canal ou data").value).toBe(long);
  // Dia na fábrica, R1-11: a busca recusada fica marcada, como em Compras, até a busca valer de novo.
  expect(filter.getAttribute("aria-invalid")).toBe("true");
  expect(screen.getByRole("table", { name: "Estoque de acabados" })).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Tentar novamente" })).toBeNull();
  fireEvent.change(filter, { target: { value: "Vila" } });
  await waitFor(() => expect(filter.getAttribute("aria-invalid")).toBe("false"));
});

test("a expedição de 1 kit diz cada número no singular", async () => {
  const sale = {
    id: "sale",
    date: "2026-11-23",
    productId: "p",
    channel: "Loja",
    quantity: 1,
    shipped: 1,
    status: "shipped",
  };
  const api = vi.fn(async (path: string) => {
    if (path === "sales") return { items: [sale], next: null };
    if (path === "sales/sale") return sale;
    if (path === "sales/products") return [{ productId: "p", name: "Vila", balance: { available: 0 } }];
    return [{ id: "only", date: "2026-11-24", quantity: 1, adjusted: 1, inspected: 1 }];
  });
  renderWithPlant(<SalesPage saleId="sale" />, { api });
  expect(await screen.findByText("1 expedida · 1 estornada · 1 inspecionada")).toBeTruthy();
});

test("a venda de R$ 0,00 só é enviada como venda grátis depois de confirmada; com total maior, sem janela", async () => {
  const productId = crypto.randomUUID();
  const puts: unknown[] = [];
  const api = vi.fn(async (path: string, method?: string, data?: unknown) => {
    if (path === "sales/products") return [{ productId, name: "Vila", balance: { available: 30 } }];
    if (path === "sales/channels") return [{ id: "store", name: "Loja" }];
    if (path === "sales/channel-terms") return [];
    if (method === "PUT") {
      puts.push(data);
      return { ...(data as object), id: "v" + puts.length, total: "0.00" };
    }
    return { items: [], next: null };
  });
  renderWithPlant(<SalesPage />, { api, actions: seller });
  await screen.findByRole("option", { name: "Vila" });
  const fill = (price: string) => {
    for (const [label, value] of [
      ["Produto", productId],
      ["Canal", "store"],
      ["Quantidade", "1"],
      ["Preço unitário (R$)", price],
      ["Data", "2026-12-11"],
    ]) {
      fireEvent.change(screen.getByLabelText(label, { exact: true }), { target: { value } });
    }
  };
  const register = () => fireEvent.click(screen.getByRole("button", { name: "Registrar venda" }));
  fill("0,00");
  register();
  const dialog = await screen.findByRole("dialog", { name: "Registrar venda grátis?" });
  expect(dialog.textContent).toContain("O total desta venda é R$ 0,00.");
  fireEvent.click(within(dialog).getByRole("button", { name: "Voltar" }));
  await waitFor(() => expect(screen.queryByRole("dialog")).toBeNull());
  expect(puts).toEqual([]);
  expect((screen.getByLabelText("Preço unitário (R$)") as HTMLInputElement).value).toBe("0,00");
  register();
  fireEvent.click(within(await screen.findByRole("dialog")).getByRole("button", { name: "Registrar venda grátis" }));
  await waitFor(() => expect(puts).toHaveLength(1));
  expect(puts[0]).toMatchObject({ unitPrice: "0.00", quantity: 1 });
  expect(await screen.findByText("Registro confirmado.")).toBeTruthy();
  fill("0,01");
  register();
  await waitFor(() => expect(puts).toHaveLength(2));
  expect(screen.queryByRole("dialog")).toBeNull();
});

/** Dia na fábrica, A1-35: a venda cancelada se distingue no histórico, sem precisar abri-la. */
test("a venda cancelada aparece marcada como cancelada no histórico", async () => {
  const valid = {
    id: "ok",
    date: "2026-12-11",
    productId: "p",
    channel: "Loja própria",
    quantity: 2,
    unitPrice: "59.90",
    total: "119.80",
    shipped: 0,
    status: "confirmed",
  };
  const cancelled = { ...valid, id: "x", status: "cancelled" };
  const api = vi.fn(async (path: string) => {
    if (path === "sales/products") return [{ productId: "p", name: "Quebra-cabeça", balance: { available: 2 } }];
    return path === "sales" ? { items: [valid, cancelled], next: null } : [];
  });
  renderWithPlant(<SalesPage />, { api, actions: seller });
  const rows = within(await screen.findByRole("table", { name: "Histórico de vendas" }))
    .getAllByRole("row")
    .slice(1);
  expect(rows.map((row) => [...row.children].map((cell) => cell.textContent?.replace(/\s/g, " ")))).toEqual(
    ["Confirmada", "Cancelada"].map((status) => [
      "11/12/2026",
      "Quebra-cabeça",
      "Loja própria",
      "2",
      "R$ 59,90",
      "R$ 119,80",
      status,
    ]),
  );
  expect(rows.map((row) => row.hasAttribute("data-void"))).toEqual([false, true]);
});

/** Dia na fábrica, A1-38: o filtro que não acha nada diz isso, em vez de deixar a área vazia. */
test("o filtro sem resultado diz que nenhuma venda foi encontrada", async () => {
  const api = vi.fn(async (path: string) => {
    if (path === "sales/products") return [{ productId: "p", name: "Vila", balance: { available: 1 } }];
    if (path.startsWith("sales?q=")) return { items: [], next: null };
    return path === "sales" ? { items: [], next: null } : [];
  });
  renderWithPlant(<SalesPage />, { api, actions: seller });
  expect(await screen.findByText("Nenhuma venda registrada.")).toBeTruthy();
  fireEvent.change(screen.getByLabelText("Filtrar por produto, canal ou data"), { target: { value: "xyz" } });
  expect(await screen.findByText("Nenhuma venda encontrada.")).toBeTruthy();
  expect(screen.queryByText("Nenhuma venda registrada.")).toBeNull();
  fireEvent.click(screen.getByRole("button", { name: "Limpar filtro" }));
  expect(await screen.findByText("Nenhuma venda registrada.")).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Limpar filtro" })).toBeNull();
});

/** Terceiro dia, Q1-07: o disponível de acabados é relido ao voltar o foco e a cada 30 s, sem recarregar a página. */
describe("o estoque de acabados aberto na tela", () => {
  const stock = (available: number) => ({
    opening: 0,
    produced: available,
    sold: 0,
    physical: available,
    reserved: 0,
    disputed: 0,
    available,
    returned: 0,
  });

  async function mount(failing = () => false) {
    let available = 2;
    const puts: unknown[] = [];
    const api = vi.fn(async (path: string, method?: string, body?: unknown) => {
      if (method === "PUT") return void puts.push(body);
      if (path === "sales/products" && failing()) throw new Error("fora do ar");
      if (path === "sales/products") return [{ productId: "p", name: "Vila", balance: stock(available) }];
      if (path === "sales/channels") return [{ id: "store", name: "Loja" }];
      return path === "sales" ? { items: [], next: null } : [];
    });
    renderWithPlant(<SalesPage />, { api, actions: seller });
    await screen.findByRole("option", { name: "Vila" });
    for (const [label, value] of [
      ["Produto", "p"],
      ["Canal", "store"],
      ["Quantidade", "8"],
      ["Preço unitário (R$)", "12,50"],
    ])
      fireEvent.change(screen.getByLabelText(label, { exact: true }), { target: { value } });
    const shown = () =>
      within(screen.getByRole("table", { name: "Estoque de acabados" })).getAllByRole("cell")[1].textContent;
    expect(shown()).toBe("2");
    return { puts, shown, restock: () => (available = 20) };
  }

  async function sellsAfter(reread: () => void | Promise<void>) {
    const { puts, shown, restock } = await mount();
    restock();
    await act(async () => reread());
    await waitFor(() => expect(shown()).toBe("20"));
    // O formulário e o que foi digitado seguem de pé, e a venda de 8 kits passa sem recarregar a página.
    expect((screen.getByLabelText("Quantidade", { exact: true }) as HTMLInputElement).value).toBe("8");
    fireEvent.click(screen.getByRole("button", { name: "Registrar venda" }));
    await screen.findByText("Registro confirmado.");
    expect(puts).toEqual([expect.objectContaining({ quantity: 8 })]);
  }

  test("relê ao voltar o foco para a janela", () => sellsAfter(() => void window.dispatchEvent(new Event("focus"))));

  test("uma releitura que falha deixa a tela e o que foi digitado como estavam", async () => {
    let down = false;
    const { shown } = await mount(() => down);
    down = true;
    await act(async () => void window.dispatchEvent(new Event("focus")));
    expect(screen.queryByText("Não foi possível carregar os dados.")).toBeNull();
    expect(shown()).toBe("2");
    expect((screen.getByLabelText("Quantidade", { exact: true }) as HTMLInputElement).value).toBe("8");
  });

  test("relê a cada 30 s", () => {
    const timers = vi.spyOn(window, "setInterval");
    return sellsAfter(() => {
      const [tick] = checkNotNull(
        timers.mock.calls.find(([, ms]) => ms === 30_000),
        "leitura a cada 30 s",
      );
      (tick as () => void)();
    }).finally(() => timers.mockRestore());
  });
});

/** Dia na fábrica, A1-37: cada recusa de Vendas diz o número que falta, marca o campo e não envia; a do servidor tem ponto. */
test("as recusas de Vendas dizem o número, marcam o campo e terminam com ponto", async () => {
  const balance = {
    opening: 5,
    opened: true,
    produced: 0,
    sold: 0,
    physical: 5,
    reserved: 3,
    available: 2,
    returned: 0,
  };
  const row = {
    id: "sale",
    productId: "p",
    date: "2026-12-11",
    quantity: 8,
    unitPrice: "40.00",
    total: "320.00",
    channel: "Loja",
    status: "confirmed",
    shipped: 5,
    adjusted: 0,
    inspected: 0,
  };
  const shipping = { id: "ship", date: "2026-12-11", quantity: 5, adjusted: 2, inspected: 0, inspections: [] };
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") throw new ApiError(409, "Saldo de acabados insuficiente");
    if (path === "sales/products") return [{ productId: "p", name: "Vila", balance }];
    if (path === "sales/channels") return [{ id: "store", name: "Loja" }];
    if (path === "sales") return { items: [row], next: null };
    if (path === "sales/sale") return row;
    return path.endsWith("/dispatches") ? [shipping] : [];
  });
  renderWithPlant(<SalesPage saleId="sale" />, { api, actions: shipper });
  const form = (button: string) =>
    checkNotNull(screen.getByRole("button", { name: button, hidden: true }).closest("form"), button);
  async function refused(button: string, values: Record<string, string>, field: string, text: string) {
    for (const [label, value] of Object.entries(values))
      fireEvent.change(await screen.findByLabelText(label, { exact: true }), { target: { value } });
    fireEvent.click(screen.getByRole("button", { name: button, hidden: true }));
    expect(await within(form(button)).findByText(text)).toBeTruthy();
    expect(screen.getByLabelText(field, { exact: true }).getAttribute("aria-invalid")).toBe("true");
  }
  await screen.findByRole("option", { name: "Loja" });
  await refused(
    "Registrar venda",
    { Produto: "p", Canal: "store", Quantidade: "80", "Preço unitário (R$)": "40", Data: "2026-12-11" },
    "Quantidade",
    "Saldo de acabados insuficiente: disponível 2 unidades.",
  );
  await refused(
    "Reconhecer estorno",
    { "Data do estorno": "2026-12-11", "Unidades estornadas": "1", "Motivo do estorno": "   " },
    "Motivo do estorno",
    "Motivo do estorno: informe um texto.",
  );
  await refused(
    "Registrar inspeção",
    { "Data da inspeção": "2026-12-11", Aproveitáveis: "0", Avariadas: "0", "Motivo da inspeção": "Teste" },
    "Aproveitáveis",
    "Informe ao menos 1 unidade aproveitável ou avariada.",
  );
  expect(api).not.toHaveBeenCalledWith(expect.anything(), "PUT", expect.anything());
  fireEvent.change(screen.getByLabelText("Quantidade", { exact: true }), { target: { value: "2" } });
  fireEvent.click(screen.getByRole("button", { name: "Registrar venda" }));
  expect(await screen.findByText("Operação recusada. Saldo de acabados insuficiente.")).toBeTruthy();
});

/** Kit de produtos (ADR 0028): as colunas do kit só aparecem quando algum produto foi separado ou usado em kit. */
test("o estoque de acabados mostra os separados para kit e os usados em kits", async () => {
  const balance = {
    opening: 30,
    produced: 0,
    sold: 0,
    returned: 0,
    physical: 28,
    reserved: 0,
    disputed: 0,
    available: 8,
  };
  const api = vi.fn(async (path: string) => {
    if (path === "sales/products")
      return [
        { productId: "s", name: "Shuriken", balance: { ...balance, bundleSeparated: 20, bundleUsed: 2 } },
        { productId: "p", name: "Kit Casinha", balance },
      ];
    return path === "sales" ? { items: [], next: null } : [];
  });
  renderWithPlant(<SalesPage />, { api, actions: seller });
  const cells = async (name: string) =>
    within(await screen.findByRole("table", { name }))
      .getAllByRole("row")
      .map((row) => [...row.children].map((cell) => cell.textContent));
  // O disponível vem logo depois do nome: é o número que a venda procura.
  expect(await cells("Estoque de acabados")).toEqual([
    ["Produto", "Disponível", "Reservado à venda", "Separados para kit", "Físico"],
    ["Shuriken", "8", "0", "20", "28"],
    ["Kit Casinha", "8", "0", "0", "28"],
  ]);
  fireEvent.click(screen.getByText("Ver movimento"));
  expect(await cells("Movimento de acabados")).toEqual([
    ["Produto", "Inicial", "Produzido líquido", "Devolvido aproveitável", "Expedido", "Usados em kits"],
    ["Shuriken", "30", "0", "0", "0", "2"],
    ["Kit Casinha", "30", "0", "0", "0", "0"],
  ]);
});

/** ADR 0055: a parcela dos ajustes só aparece quando algum produto foi ajustado, e a conta do físico fecha. */
test("o movimento de acabados mostra os ajustes do estoque só quando há", async () => {
  const balance = {
    opening: 10,
    produced: 4,
    sold: 5,
    returned: 1,
    physical: 7,
    reserved: 0,
    disputed: 0,
    available: 7,
    adjusted: -3,
  };
  const products = [{ productId: "p", name: "Kit Casinha", balance }];
  const api = vi.fn(async (path: string) =>
    path === "sales/products" ? products : path === "sales" ? { items: [], next: null } : [],
  );
  renderWithPlant(<SalesPage />, { api, actions: seller });
  fireEvent.click(await screen.findByText("Ver movimento"));
  const rows = within(await screen.findByRole("table", { name: "Movimento de acabados" })).getAllByRole("row");
  expect(rows.map((row) => [...row.children].map((cell) => cell.textContent))).toEqual([
    ["Produto", "Inicial", "Produzido líquido", "Devolvido aproveitável", "Expedido", "Ajustes do estoque"],
    ["Kit Casinha", "10", "4", "1", "5", "-3"],
  ]);
});

test("os kits em disputa por recontagem aparecem no estoque de acabados, e a venda recusada cita a disputa", async () => {
  const balance = {
    opening: 10,
    produced: 19,
    sold: 21,
    returned: 1,
    physical: 9,
    reserved: 0,
    disputed: 12,
    available: 0,
  };
  const api = vi.fn(async (path: string) => {
    if (path === "sales/products") return [{ productId: "p", name: "Kit Casinha", balance }];
    if (path === "sales/channels") return [{ id: "store", name: "Loja" }];
    return path === "sales" ? { items: [], next: null } : [];
  });
  renderWithPlant(<SalesPage />, { api, actions: seller });
  const table = await screen.findByRole("table", { name: "Estoque de acabados" });
  const headers = within(table)
    .getAllByRole("columnheader")
    .map((h) => h.textContent);
  const cells = within(table)
    .getAllByRole("cell")
    .map((c) => c.textContent);
  expect(cells[headers.indexOf("Em disputa por recontagem")]).toBe("12");
  await screen.findByRole("option", { name: "Loja" });
  expect(screen.getByLabelText<HTMLInputElement>("Disponível").value).toBe("—");
  for (const [label, value] of Object.entries({
    Produto: "p",
    Canal: "store",
    Quantidade: "1",
    "Preço unitário (R$)": "40",
    Data: "2026-11-27",
  }))
    fireEvent.change(screen.getByLabelText(label, { exact: true }), { target: { value } });
  // O disponível do produto escolhido aparece no próprio formulário.
  expect(screen.getByLabelText<HTMLInputElement>("Disponível").value).toBe("0 unidades");
  fireEvent.click(screen.getByRole("button", { name: "Registrar venda" }));
  expect(
    await screen.findByText(
      "Saldo de acabados insuficiente: disponível 0 unidades; 12 unidades em disputa aguardam a recontagem da produção.",
    ),
  ).toBeTruthy();
  expect(api).not.toHaveBeenCalledWith(expect.anything(), "PUT", expect.anything());
});

test("o cancelamento não aceita data anterior à da venda: diz a data e marca o campo", async () => {
  const row = {
    id: "c",
    productId: "p",
    date: "2026-12-11",
    quantity: 2,
    unitPrice: "59.90",
    total: "119.80",
    channel: "Loja",
    status: "confirmed",
    shipped: 0,
  };
  const api = vi.fn(async (path: string) => {
    if (path === "sales/products") return [{ productId: "p", name: "Vila", balance: { available: 0 } }];
    if (path === "sales") return { items: [row], next: null };
    if (path === "sales/c") return row;
    return [];
  });
  renderWithPlant(<SalesPage saleId="c" />, { api, actions: seller });
  const date = await screen.findByLabelText("Data do cancelamento");
  expect(date.getAttribute("min")).toBe("2026-12-11");
  fireEvent.change(date, { target: { value: "2026-12-10" } });
  // O clique passa pela validação do navegador, que barra a data antes do mínimo: a recusa sai da tela (Terceiro dia, T1-11).
  fireEvent.click(screen.getByRole("button", { name: "Confirmar cancelamento", hidden: true }));
  expect(
    await screen.findByText("A data do cancelamento não pode ser anterior à data da venda (11/12/2026)."),
  ).toBeTruthy();
  expect(date.getAttribute("aria-invalid")).toBe("true");
  expect(api).not.toHaveBeenCalledWith(expect.anything(), "PUT", expect.anything());
});

test("a data de Registrar venda começa em hoje; vazia ou futura, a tela diz o porquê e marca o campo, sem a bolha", async () => {
  const api = vi.fn(async (path: string) => {
    if (path === "sales/products") return [{ productId: "p", name: "Vila", balance: { available: 5 } }];
    if (path === "sales/channels") return [{ id: "store", name: "Loja" }];
    return path === "sales" ? { items: [], next: null } : [];
  });
  renderWithPlant(<SalesPage />, { api, actions: seller });
  await screen.findByRole("option", { name: "Vila" });
  for (const [label, value] of [
    ["Produto", "p"],
    ["Canal", "store"],
    ["Quantidade", "1"],
    ["Preço unitário (R$)", "12,50"],
  ])
    fireEvent.change(screen.getByLabelText(label, { exact: true }), { target: { value } });
  const date = screen.getByLabelText<HTMLInputElement>("Data", { exact: true });
  const today = todayIn(DEFAULT_TIME_ZONE);
  expect(date.value).toBe(today);
  const attempt = async (value: string, text: string) => {
    fireEvent.change(date, { target: { value } });
    // O clique passa pela validação do navegador, que barra a data vazia ou fora da faixa: a recusa sai da tela (Terceiro dia, Q1-08).
    fireEvent.click(screen.getByRole("button", { name: "Registrar venda" }));
    expect(await screen.findByText(text)).toBeTruthy();
    expect(date.getAttribute("aria-invalid")).toBe("true");
  };
  await attempt("", "Data: informe uma data.");
  await attempt("2099-01-01", "Data: informe uma data até " + formatDate(today) + ".");
  fireEvent.change(date, { target: { value: today } });
  expect(date.getAttribute("aria-invalid")).toBe("false");
  expect(api).not.toHaveBeenCalledWith(expect.anything(), "PUT", expect.anything());
});

test("a expedição e o estorno acima do que cabe dizem o porquê e marcam o campo, sem a bolha do navegador", async () => {
  const row = {
    id: "sale",
    productId: "p",
    date: "2026-12-11",
    quantity: 8,
    unitPrice: "40.00",
    total: "320.00",
    channel: "Loja",
    status: "confirmed",
    shipped: 5,
    adjusted: 0,
    inspected: 0,
  };
  const shipping = { id: "ship", date: "2026-12-11", quantity: 5, adjusted: 2, inspected: 0, inspections: [] };
  const api = vi.fn(async (path: string) => {
    if (path === "sales/products") return [{ productId: "p", name: "Vila", balance: { available: 0 } }];
    if (path === "sales") return { items: [row], next: null };
    if (path === "sales/sale") return row;
    return path.endsWith("/dispatches") ? [shipping] : [];
  });
  renderWithPlant(<SalesPage saleId="sale" />, { api, actions: seller });
  async function refused(button: string, values: Record<string, string>, field: string, text: string) {
    for (const [label, value] of Object.entries(values))
      fireEvent.change(await screen.findByLabelText(label, { exact: true }), { target: { value } });
    // O clique passa pela validação do navegador, que barra o número acima do `max` antes do envio.
    fireEvent.click(screen.getByRole("button", { name: button, hidden: true }));
    expect(await screen.findByText(text)).toBeTruthy();
    expect(screen.getByLabelText(field, { exact: true }).getAttribute("aria-invalid")).toBe("true");
  }
  await refused(
    "Registrar expedição",
    { "Data da expedição": "2026-12-11", "Unidades a expedir": "4" },
    "Unidades a expedir",
    "A expedição cabe até 3 unidades: 8 vendidas, 5 já expedidas.",
  );
  await refused(
    "Reconhecer estorno",
    { "Data do estorno": "2026-12-11", "Unidades estornadas": "4", "Motivo do estorno": "Devolução" },
    "Unidades estornadas",
    "O estorno cabe até 3 unidades: 5 expedidas, 2 já estornadas.",
  );
  expect(api).not.toHaveBeenCalledWith(expect.anything(), "PUT", expect.anything());
});

test("a venda expedida em parte diz quanto saiu, e cada remessa diz a hora do registro", async () => {
  const sale = {
    id: "sale",
    date: "2026-12-09",
    productId: "p",
    channel: "Loja",
    quantity: 10,
    shipped: 6,
    status: "confirmed",
  };
  const dispatches = [
    { id: "old", date: "2026-12-09", quantity: 1, adjusted: 0, inspected: 0, recordedAt: null },
    { id: "late", date: "2026-12-10", quantity: 2, adjusted: 0, inspected: 0, recordedAt: "2026-12-11T17:56:00Z" },
    { id: "today", date: "2026-12-11", quantity: 3, adjusted: 0, inspected: 0, recordedAt: "2026-12-11T17:40:00Z" },
  ];
  const api = vi.fn(async (path: string) => {
    if (path === "sales") return { items: [sale], next: null };
    if (path === "sales/sale") return sale;
    if (path === "sales/products") return [{ productId: "p", name: "Vila", balance: { available: 4 } }];
    return dispatches;
  });
  renderWithPlant(<SalesPage saleId="sale" />, { api, timeZone: "America/Sao_Paulo" });
  expect(await screen.findByRole("heading", { name: "Vila · Expedida em parte (6 de 10)" })).toBeTruthy();
  // A remessa do dia mostra a hora; a lançada com data anterior diz quando foi registrada; a antiga, sem hora gravada, só a data.
  expect(
    within(await screen.findByRole("combobox", { name: "Expedição" }))
      .getAllByRole("option")
      .map((option) => option.textContent),
  ).toEqual([
    "09/12/2026 · 1 unidade",
    "10/12/2026 · 2 unidades · registrada em 11/12/2026 14:56",
    "11/12/2026 14:40 · 3 unidades",
  ]);
});

test("a inspeção cabe só nos kits estornados, e a lançada errada é estornada", async () => {
  const row = {
    id: "sale",
    productId: "p",
    date: "2026-11-23",
    quantity: 8,
    unitPrice: "40.00",
    total: "320.00",
    channel: "Loja",
    status: "confirmed",
    shipped: 5,
    adjusted: 3,
    inspected: 2,
  };
  const untouched = { id: "none", date: "2026-11-24", quantity: 2, adjusted: 0, inspected: 0, inspections: [] };
  const returned = {
    id: "ship",
    date: "2026-11-24",
    quantity: 3,
    adjusted: 3,
    inspected: 2,
    inspections: [
      { id: "wrong", date: "2026-11-25", good: 2, damaged: 0, reason: "Teste sem estorno", reversedOn: null },
      { id: "old", date: "2026-11-25", good: 1, damaged: 0, reason: "Antiga", reversedOn: "2026-11-26" },
    ],
  };
  const [wrong, old] = returned.inspections;
  let reversed = false;
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") {
      reversed = true;
      return row;
    }
    if (path === "sales/products") return [{ productId: "p", name: "Vila", balance: { available: 2 } }];
    if (path === "sales") return { items: [row], next: null };
    if (path === "sales/sale") return row;
    if (!path.endsWith("/dispatches")) return [];
    return [
      untouched,
      reversed ? { ...returned, inspected: 0, inspections: [{ ...wrong, reversedOn: "2026-11-26" }, old] } : returned,
    ];
  });
  renderWithPlant(<SalesPage saleId="sale" dispatchId="none" />, { api, actions: shipper });
  expect(
    await screen.findByText(
      "Nenhuma unidade foi estornada nesta expedição: reconheça o estorno comercial antes da inspeção física.",
    ),
  ).toBeTruthy();
  expect(screen.queryByText("Inspeção física da devolução")).toBeNull();
  fireEvent.change(screen.getByRole("combobox", { name: "Expedição" }), { target: { value: "ship" } });
  const form = (button: string) =>
    checkNotNull(screen.getByRole("button", { name: button, hidden: true }).closest("form"), button);
  for (const [label, value] of Object.entries({
    "Data da inspeção": "2026-11-26",
    Aproveitáveis: "2",
    Avariadas: "0",
    "Motivo da inspeção": "Retorno",
  }))
    fireEvent.change(await screen.findByLabelText(label, { exact: true }), { target: { value } });
  fireEvent.click(screen.getByRole("button", { name: "Registrar inspeção", hidden: true }));
  expect(
    await within(form("Registrar inspeção")).findByText(
      "A inspeção cabe até 1 unidade: 3 estornadas nesta expedição, 2 já inspecionadas.",
    ),
  ).toBeTruthy();
  expect(screen.getByLabelText("Aproveitáveis").getAttribute("aria-invalid")).toBe("true");
  // As inspeções da remessa aparecem com o que voltou; a estornada diz quando, e só a outra pode ser estornada.
  const inspections = within(screen.getByRole("table", { name: "Inspeções da expedição", hidden: true }));
  const rows = inspections.getAllByRole("row", { hidden: true }).slice(1) as HTMLTableRowElement[];
  expect(rows.map((r) => [...r.cells].map((cell) => cell.textContent))).toEqual([
    ["25/11/2026", "2", "0", "Teste sem estorno", "Estornar"],
    ["25/11/2026", "1", "0", "Antiga", "Estornada em 26/11/2026"],
  ]);
  expect(screen.queryByLabelText("Motivo do estorno da inspeção")).toBeNull();
  fireEvent.click(inspections.getByRole("button", { name: "Estornar", hidden: true }));
  fireEvent.change(screen.getByLabelText("Data do estorno da inspeção", { exact: true }), {
    target: { value: "2026-11-26" },
  });
  fireEvent.change(screen.getByLabelText("Motivo do estorno da inspeção", { exact: true }), {
    target: { value: "Os kits não voltaram" },
  });
  fireEvent.click(screen.getByRole("button", { name: "Estornar inspeção", hidden: true }));
  const dialog = within(await screen.findByRole("dialog", { name: "Estornar inspeção?" }));
  expect(
    dialog.getByText("2 unidades aproveitáveis saem do estoque de acabados, e a expedição volta a aceitar inspeção."),
  ).toBeTruthy();
  fireEvent.click(dialog.getByRole("button", { name: "Confirmar estorno da inspeção" }));
  await waitFor(() =>
    expect(api).toHaveBeenCalledWith(
      expect.stringMatching(/^sales\/sale\/dispatches\/ship\/inspections\/wrong\/reversals\/[\w-]+$/),
      "PUT",
      { date: "2026-11-26", reason: "Os kits não voltaram" },
    ),
  );
  // Estornada, a linha perde o botão, o formulário sai e a confirmação fica.
  await waitFor(() => expect(screen.queryByLabelText("Motivo do estorno da inspeção")).toBeNull());
  expect(inspections.getAllByText("Estornada em 26/11/2026")).toHaveLength(2);
  expect(inspections.queryByRole("button", { name: "Estornar", hidden: true })).toBeNull();
  expect(screen.getByText("Registro confirmado.")).toBeTruthy();
});

/** Auditoria de UI, itens 1 e 68: registrar vem primeiro, e clicar numa venda leva a tela até ela. */
test("clicar na venda leva a tela ao título dela, e clicar de novo volta a ele", async () => {
  const sale = { id: "v", date: "2026-12-11", productId: "p", channel: "Loja", quantity: 1, shipped: 0 };
  let failed = false;
  const api = vi.fn(async (path: string) => {
    if (path === "sales/products") return [{ productId: "p", name: "Vila", balance: { available: 1 } }];
    if (path === "sales") return { items: [{ ...sale, status: "confirmed" }], next: null };
    if (path === "sales/v" && !failed) {
      failed = true;
      throw Error("rede");
    }
    return path === "sales/v" ? { ...sale, status: "confirmed" } : [];
  });
  const scroll = vi.spyOn(Element.prototype, "scrollIntoView");
  renderWithPlant(<SalesPage />, { api, actions: seller });
  const open = await screen.findByRole("button", { name: "Abrir venda de 11/12/2026, Vila, Loja" });
  const register = await screen.findByRole("button", { name: "Registrar venda" });
  const stock = screen.getByRole("heading", { name: "Estoque de acabados" });
  expect(register.compareDocumentPosition(stock) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy();
  fireEvent.click(open);
  expect(await screen.findByText("Não foi possível carregar a venda.")).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Tentar novamente" }));
  const title = () => screen.getByRole("heading", { name: "Vila · Confirmada" });
  await waitFor(() => expect(document.activeElement).toBe(title()));
  expect(open.getAttribute("aria-pressed")).toBe("true");
  expect(scroll).toHaveBeenCalledTimes(1);
  open.focus();
  fireEvent.click(open);
  expect(document.activeElement).toBe(title());
  expect(scroll).toHaveBeenCalledTimes(2);
  await settled();
});

test("a falha diz qual parte de Vendas não carregou, e o registro fica quando só o histórico falha", async () => {
  const down = new Set(["sales/products", "sales"]);
  const api = vi.fn(async (path: string) => {
    if (down.delete(path)) throw Error("rede");
    if (path === "sales/products") return [{ productId: "p", name: "Vila", balance: { available: 1 } }];
    return path === "sales" ? { items: [], next: null } : [];
  });
  renderWithPlant(<SalesPage />, { api, actions: seller });
  expect(await screen.findByText("Não foi possível carregar o estoque de acabados.")).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Tentar novamente" }));
  expect(await screen.findByText("Não foi possível carregar o histórico de vendas.")).toBeTruthy();
  expect(await screen.findByRole("button", { name: "Registrar venda" })).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Tentar novamente" }));
  expect(await screen.findByText("Nenhuma venda registrada.")).toBeTruthy();
});

test("sem canal habilitado, quem abre Custos vai direto a eles", async () => {
  const api = vi.fn(async (path: string) => {
    if (path === "sales/products") return [{ productId: "p", name: "Vila", balance: { available: 1 } }];
    return path === "sales" ? { items: [], next: null } : [];
  });
  const view = renderWithPlant(<SalesPage />, { api, actions: [...seller, "costs.read"] });
  fireEvent.click(await screen.findByRole("button", { name: "Abrir Custos e preços" }));
  expect(view.navigate).toHaveBeenCalledWith({ page: "costs" });
});

/** Validação da auditoria de UI: um amarelo só no cartão da venda, e as datas começam em hoje no fuso da fábrica. */
test("só a próxima ação da venda fica em destaque, e as datas dela começam em hoje, no calendário da fábrica", async () => {
  const row = {
    id: "sale",
    productId: "p",
    date: "2026-12-11",
    quantity: 8,
    unitPrice: "40.00",
    total: "320.00",
    channel: "Loja",
    status: "confirmed",
    shipped: 5,
    adjusted: 1,
    inspected: 0,
  };
  const shipping = { id: "ship", date: "2026-12-11", quantity: 5, adjusted: 1, inspected: 0, inspections: [] };
  const api = vi.fn(async (path: string, method?: string) => {
    if (method === "PUT") return Object.assign(row, { shipped: 8, status: "shipped" });
    if (path === "sales/products") return [{ productId: "p", name: "Vila", balance: { available: 2 } }];
    if (path === "sales") return { items: [row], next: null };
    if (path === "sales/sale") return row;
    return path.endsWith("/dispatches") ? [shipping] : [];
  });
  // Um fuso que quase sempre está num dia diferente do UTC.
  const timeZone = "Pacific/Kiritimati";
  renderWithPlant(<SalesPage saleId="sale" />, { api, actions: shipper, timeZone });
  const button = (name: string) => screen.getByRole("button", { name, hidden: true });
  await screen.findByRole("button", { name: "Registrar expedição" });
  for (const label of ["Data da expedição", "Data do estorno", "Data da inspeção"])
    expect(screen.getByLabelText<HTMLInputElement>(label, { exact: true }).value).toBe(todayIn(timeZone));
  // Há o que expedir: a expedição é a próxima, a inspeção fica neutra e o estorno, vermelho.
  expect(button("Registrar expedição").closest(".sale-later, .sale-danger")).toBeNull();
  expect(button("Reconhecer estorno").closest(".sale-danger")).toBeTruthy();
  expect(button("Registrar inspeção").closest(".sale-later")).toBeTruthy();
  fireEvent.change(screen.getByLabelText("Unidades a expedir"), { target: { value: "3" } });
  fireEvent.click(button("Registrar expedição"));
  await waitFor(() => expect(screen.queryByLabelText("Unidades a expedir")).toBeNull());
  expect(api).toHaveBeenCalledWith(expect.stringContaining("sales/sale/dispatches/"), "PUT", {
    date: todayIn(timeZone),
    quantity: 3,
  });
  // Tudo expedido: a próxima passa a ser a inspeção.
  expect(button("Registrar inspeção").closest(".sale-later, .sale-danger")).toBeNull();
  expect(button("Reconhecer estorno").closest(".sale-danger")).toBeTruthy();
});

/** Achado 18 do manual: a venda aberta diz quem a registrou, para quem vê os nomes. */
test("a venda aberta diz quem a registrou", async () => {
  const sold = {
    id: "v",
    productId: "p",
    date: "2026-12-11",
    channel: "Loja própria",
    quantity: 2,
    unitPrice: null,
    total: null,
    shipped: 0,
    adjusted: 0,
    inspected: 0,
    status: "confirmed",
  };
  const show = async (sale: object) => {
    const api = vi.fn(async (path: string) => {
      if (path === "sales/products") return [{ productId: "p", name: "Quebra-cabeça", balance: { available: 2 } }];
      if (path === "sales") return { items: [sale], next: null };
      return path === "sales/v" ? sale : [];
    });
    renderWithPlant(<SalesPage />, { api, actions: seller });
    fireEvent.click(await screen.findByRole("button", { name: /^Abrir venda/ }));
    return (await screen.findByRole("region", { name: "Venda selecionada" })).textContent;
  };
  expect(await show({ ...sold, actorName: "Vendedora" })).toContain("Registrada por Vendedora");
  cleanup();
  expect(await show({ ...sold, actorName: null })).not.toContain("Registrada por");
});
