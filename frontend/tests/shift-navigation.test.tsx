import React from "react";
import { fireEvent, screen, waitFor, within } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { ShiftDashboard } from "../packages/dashboard/src";
import { PurchasesPage } from "../packages/purchasing/src";
import { StockPage } from "../packages/stock/src";
import { renderWithPlant } from "./support/renderWithPlant";
import { checkNotNull } from "./support/checkNotNull";

afterEach(() => vi.restoreAllMocks());

const plate = { id: "plate", code: "PL", name: "Placa", unitId: "unit", unitCode: "PL", canReceive: true };

test("compra aberta pelo painel mantém a origem, permite voltar ao histórico e repetir o resumo", async () => {
  const purchase = {
    id: "first",
    materialId: plate.id,
    date: "2026-11-25",
    supplier: "Serraria A",
    quantity: "4",
    amount: "20",
    reversed: false,
  };
  let summaryAttempts = 0;
  const api = vi.fn(async (path: string) => {
    if (path === "purchases/materials") return [plate];
    const second = { ...purchase, id: "second", supplier: "Serraria B", reversed: true };
    if (path === "purchases?id=second") return { items: [second], next: null };
    if (path === "purchases" || path === "purchases?materialId=plate") return { items: [purchase, second], next: null };
    expect(path).toBe("purchases/summary?materialId=plate&supplier=");
    if (++summaryAttempts === 1) throw Error("Falha ao consultar o resumo");
    return { quantity: "0", amount: "0.00", last: null, average: null };
  });
  const view = renderWithPlant(<PurchasesPage purchaseId="second" />, { api });
  const list = await screen.findByRole("list");
  expect(within(list).getByText(/Serraria B.*Estornada/)).toBeTruthy();
  expect(within(list).queryByText(/Serraria A/)).toBeNull();
  // Terceiro dia, T1-09: "Ver todas as compras" muda o endereço (sem a compra), e recarregar continua com todas.
  fireEvent.click(screen.getByRole("button", { name: "Ver todas as compras" }));
  expect(view.navigate).toHaveBeenCalledWith({ page: "purchases" });
  view.rerender(<PurchasesPage />);
  expect(await within(list).findByText(/Serraria A/)).toBeTruthy();
  expect(screen.queryByRole("button", { name: "Ver todas as compras" })).toBeNull();
  expect(screen.queryByText("Estornar compra")).toBeNull();
  fireEvent.change(screen.getByLabelText("Material"), { target: { value: plate.id } });
  fireEvent.click(await screen.findByRole("button", { name: "Tentar novamente" }));
  await screen.findByText(/Último preço: — · Custo médio: —/);
  expect(summaryAttempts).toBe(2);
});

test("produção interna identifica a OS pelo número e a pessoa no extrato do intermediário", async () => {
  const api = vi.fn(async (path: string) => {
    if (path === "stock/materials") return [{ ...plate, category: "subproduct", usedIn: [] }];
    if (path === "stock/items/plate/photo") return { dataUrl: null };
    expect(path).toBe("stock/materials/plate");
    return {
      physical: "58",
      available: "58",
      reserved: "0",
      unitCode: "PL",
      movements: [
        {
          kind: "internal",
          requestId: "receipt",
          sourceId: null,
          quantity: "58",
          occurredAt: "2026-11-25T12:00:00Z",
          orderId: "os-41",
          orderNumber: 41,
          receiptId: "parcial-1",
          actorName: "Ana",
        },
      ],
    };
  });
  renderWithPlant(<StockPage materialId={plate.id} />, {
    api,
    actions: ["stock.write"],
    accountId: "operator",
    plantId: "factory",
  });
  const ledger = await screen.findByRole("table", { name: "Extrato de movimentos" });
  expect(screen.getByRole("tab", { name: "Subprodutos", selected: true })).toBeTruthy();
  expect(screen.getByText("Nenhuma ficha vigente usa este subproduto.")).toBeTruthy();
  // Dia na fábrica, A1-45: nem a OS nem a conferência pelo identificador interno.
  const row = checkNotNull(
    within(ledger).getByText("Produção interna · OS-0041 · Ana").closest("tr"),
    "linha do extrato",
  );
  expect(row.textContent).not.toMatch(/os-41|parcial-1/);
  expect(within(row).getByRole("cell", { name: "58 PL" })).toBeTruthy();
  expect(within(row).queryByRole("button", { name: "Estornar" })).toBeNull();
});

test("painel com acesso parcial abre a compra histórica e distingue uma entrega singular", async () => {
  const asOf = "2026-11-28T12:00:00Z";
  const api = vi.fn(async (path: string) => {
    if (path === "dashboard/current/assembly")
      return {
        asOf,
        rows: [
          { productId: "kit", productName: "Kit", version: 1, kits: 0, limitingParts: [] },
          {
            productId: "kit",
            productName: "Kit",
            version: 2,
            kits: 1,
            limitingParts: [
              "Casinha Branca",
              "Moinho DOURADO",
              "Árvore Verde",
              "Casinha Branca",
              "[MONTAGEM FINAL]",
              "Gabarito [MONTAGEM FINAL]",
            ],
          },
        ],
      };
    if (path === "dashboard/current/outsourcing")
      return {
        asOf,
        rows: [
          {
            partner: "Oficina",
            unit: "produto",
            openLots: 1,
            pending: 1,
            lots: [{ shipmentId: "lote", lotNumber: 2, orderNumber: 9, quantity: 1, pending: 1 }],
          },
        ],
      };
    expect(path).toMatch(/^dashboard\?/);
    return [
      {
        kind: "purchase",
        sourceId: "old-purchase",
        label: "Compra histórica",
        date: "2026-11-28",
        quantity: "15",
        unit: "R$",
      },
    ];
  });
  const { navigate: open } = renderWithPlant(<ShiftDashboard />, {
    api: api,
    actions: ["planning.read", "outsourcing.read", "purchases.read"],
  });
  const capacity = await screen.findByRole("region", { name: "Capacidade de montagem" });
  const firstSheet = within(await within(capacity).findByRole("group", { name: "Kit · V1" }));
  expect(firstSheet.getByText("0 unidades")).toBeTruthy();
  expect(firstSheet.getByRole("heading", { name: "Componentes limitantes · 0" })).toBeTruthy();
  expect(firstSheet.queryByRole("list")).toBeNull();
  const nextSheet = within(capacity).getByRole("group", { name: "Kit · V2" });
  expect(within(nextSheet).getByText("1 unidade")).toBeTruthy();
  expect(within(nextSheet).getByRole("heading", { name: "Componentes limitantes · 6" })).toBeTruthy();
  const tags = within(nextSheet).getAllByRole("listitem");
  expect(tags.map((tag) => [tag.textContent, tag.getAttribute("data-color")])).toEqual([
    ["Casinha Branca", "white"],
    ["Moinho DOURADO", "gold"],
    ["Árvore Verde", "green"],
    ["Casinha Branca", "white"],
    ["Montagem final", null],
    ["Gabarito [MONTAGEM FINAL]", null],
  ]);
  expect(tags[4].querySelector('svg[aria-hidden="true"]')).toBeTruthy();
  expect(tags[5].querySelector("svg")).toBeNull();
  fireEvent.click(within(nextSheet).getByRole("button", { name: "Kit · V2" }));
  expect(open).toHaveBeenCalledWith({ page: "planning", productId: "kit", version: 2 });
  const services = screen.getByRole("region", { name: "Serviços de terceiros" });
  expect(within(services).getByText("1 de 1 produto a entregar")).toBeTruthy();
  expect(within(services).getByRole("cell", { name: "1 produto" })).toBeTruthy();
  fireEvent.click(screen.getByRole("button", { name: "Abrir compra", hidden: true }));
  expect(open).toHaveBeenCalledWith({ page: "purchases", purchaseId: "old-purchase" });
  expect(screen.queryByRole("heading", { name: "Gestão" })).toBeNull();
  expect(api.mock.calls.some(([path]) => path.includes("/materials") || path.includes("/management"))).toBe(false);

  const visibility = vi.spyOn(document, "visibilityState", "get").mockReturnValue("hidden");
  api.mockClear();
  fireEvent(document, new Event("visibilitychange"));
  expect(api).not.toHaveBeenCalled();
  visibility.mockReturnValue("visible");
  fireEvent(document, new Event("visibilitychange"));
  await waitFor(() =>
    expect(api).toHaveBeenCalledWith("dashboard/current/assembly", "GET", undefined, expect.any(AbortSignal)),
  );
});
