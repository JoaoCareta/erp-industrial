import React from "react";
import { act, fireEvent, screen, waitFor, within } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { ShiftDashboard } from "../packages/dashboard/src";
import { renderWithPlant } from "./support/renderWithPlant";
import type { Action } from "../packages/shared/src/session/PlantSession";
import { checkNotNull } from "./support/checkNotNull";
import { fortnightItem, fortnightView } from "./support/fortnight";

const asOf = "2026-11-24T17:00:00Z";
const actions: Action[] = [
  "dashboard.read",
  "production.read",
  "stock.read",
  "planning.read",
  "outsourcing.read",
  "sales.read",
  "dashboard.management",
];
const wood = fortnightItem({
  id: "wood",
  name: "Placa MDF",
  unit: "PL",
  free: "20",
  total: "25",
  demand: "30",
  suggestion: "10",
});
const data: Record<string, unknown[]> = {
  stages: [
    {
      stage: "Corte",
      cardCount: 1,
      quantity: "4",
      cards: [{ orderId: "order", orderNumber: 7, pieceIndex: 0, stepIndex: 0, pieceName: "Casinha", quantity: "4" }],
    },
  ],
  "stock-alerts": [],
  assembly: [{ productId: "vila", productName: "Vila", version: 2, kits: 5, limitingParts: ["Casinha"] }],
  outsourcing: [
    {
      partner: "Oficina",
      unit: "kit",
      openLots: 1,
      pending: 5,
      lots: [{ shipmentId: "lot", lotNumber: 104, orderId: "order", orderNumber: 7, quantity: 100, pending: 5 }],
    },
  ],
};
function read(path: string) {
  if (path === "dashboard/current/fortnight") return fortnightView({ materials: [wood] });
  if (path.startsWith("dashboard/current/"))
    return { asOf, rows: data[checkNotNull(path.split("/").pop(), "painel na rota")] };
  if (path.startsWith("dashboard/management/sales"))
    return {
      total: "320.00",
      entries: [
        {
          id: "ship",
          sourceId: "sale",
          dispatchId: "ship",
          kind: "shipment",
          date: "2026-11-24",
          label: "Vila",
          quantity: 10,
          unitPrice: "40",
          amount: "400",
        },
        {
          id: "credit",
          sourceId: "sale",
          dispatchId: "ship",
          kind: "adjustment",
          date: "2026-11-26",
          label: "Vila",
          quantity: -2,
          unitPrice: "40",
          amount: "-80",
        },
      ],
    };
  if (path.startsWith("dashboard/management/outsourcing")) return { total: "200", entries: [] };
  return [];
}
test("saldos têm origem selecionada, datas só alteram movimentos e valores reconciliam", async () => {
  const api = vi.fn(async (path: string) => read(path));
  const { navigate: open } = renderWithPlant(<ShiftDashboard />, { api, actions: actions });
  const materials = await screen.findByRole("region", { name: "Matéria-prima" });
  expect(within(materials).getByText("Comprar 10,00 PL")).toBeTruthy();
  fireEvent.click(within(materials).getByRole("button", { name: "Placa MDF" }));
  expect(open).toHaveBeenCalledWith({ page: "stock", materialId: "wood" });
  fireEvent.click(screen.getByRole("button", { name: "Corte" }));
  expect(open).toHaveBeenCalledWith({ page: "kanban", stage: "Corte" });
  fireEvent.click(screen.getByRole("button", { name: /Vila · V2/ }));
  expect(open).toHaveBeenCalledWith({ page: "planning", productId: "vila", version: 2 });
  fireEvent.click(screen.getByRole("button", { name: /Lote.*OS-0007/ }));
  expect(open).toHaveBeenCalledWith({ page: "outsourcing", lotId: "lot" });
  expect(await screen.findByText(/R\$ 320,00/)).toBeTruthy();
  expect(screen.getByText(/R\$ 200,00/)).toBeTruthy();
  // Varredura V12: o lançamento da Gestão mostra a data no formato do Brasil.
  expect(document.querySelector('time[datetime="2026-11-24"]')?.textContent).toBe("24/11/2026");
  const count = () => api.mock.calls.filter(([path]) => path.includes("/current/")).length;
  const initial = count();
  fireEvent.change(screen.getByLabelText("Início do período"), { target: { value: "2026-01-01" } });
  await waitFor(() => expect(api.mock.calls.some(([p]) => p.includes("management/sales?from=2026-01-01"))).toBe(true));
  expect(count()).toBe(initial);
  fireEvent.click(screen.getByRole("button", { name: "Atualizar" }));
  await waitFor(() => expect(count()).toBe(initial * 2));
});
test("o painel mostra o alerta de estoque negativo com material, OS e quanto falta", async () => {
  const alert = { materialId: "cola", name: "Cola", unitCode: "g", free: "-3", orderNumber: 7 };
  const api = vi.fn(async (path: string) =>
    path.endsWith("/stock-alerts")
      ? { asOf, rows: [alert, { ...alert, materialId: "fita", name: "Fita", orderNumber: null }] }
      : read(path),
  );
  const { navigate } = renderWithPlant(<ShiftDashboard />, { api, actions });
  const block = await screen.findByRole("region", { name: "Estoque negativo" });
  const row = checkNotNull(
    (await within(block).findByRole("button", { name: "Cola" })).closest("tr"),
    "linha do alerta",
  );
  expect(within(row).getByText("OS-0007")).toBeTruthy();
  expect(within(row).getByText("3 g")).toBeTruthy();
  fireEvent.click(within(row).getByRole("button", { name: "Cola" }));
  expect(navigate).toHaveBeenCalledWith({ page: "stock", materialId: "cola" });
  expect(within(block).getByRole("button", { name: "Fita" })).toBeTruthy();
});
test("sem alerta, o bloco não aparece", async () => {
  const api = vi.fn(async (path: string) => read(path));
  renderWithPlant(<ShiftDashboard />, { api, actions });
  await screen.findByRole("region", { name: "Matéria-prima" });
  await waitFor(() => expect(api.mock.calls.some(([p]) => p.endsWith("/stock-alerts"))).toBe(true));
  expect(screen.queryByRole("region", { name: "Estoque negativo" })).toBeNull();
});
test("etapa formata a quantidade inteira das três ordens sem arredondar as últimas peças", async () => {
  const api = vi.fn(async (path: string) =>
    path.endsWith("/stages")
      ? { asOf, rows: [{ stage: "Corte", cardCount: 3, quantity: "13835058042397261827" }] }
      : [],
  );
  renderWithPlant(<ShiftDashboard />, { api, actions: ["production.read"] });
  expect(await screen.findByText("13.835.058.042.397.261.827")).toBeTruthy();
});
test("operador vê etapas e uma falha pode ser recuperada sem apresentar saldo zero", async () => {
  let failed = true;
  const api = vi.fn(async (path: string) => {
    if (path.endsWith("/stages") && failed) throw Error("fonte indisponível");
    return path.endsWith("/stages") ? { asOf, rows: [] } : read(path);
  });
  renderWithPlant(<ShiftDashboard />, { api, actions: ["production.read"] });
  const stages = await screen.findByRole("region", { name: "Produção por etapa" });
  failed = false;
  fireEvent.click(await within(stages).findByRole("button", { name: "Tentar novamente" }));
  await within(stages).findByText(/0 etapas/);
  expect(api.mock.calls.every(([p]) => !p.includes("management") && !p.includes("assembly"))).toBe(true);
});

test("reabre expedição, liberação e compra estornada e recupera a consulta da Gestão", async () => {
  let failed = true;
  const api = vi.fn(async (path: string) => {
    if (path.includes("management/outsourcing")) {
      if (failed) throw Error();
      return {
        total: "200",
        entries: [
          {
            id: "entry",
            sourceId: "ext",
            kind: "release",
            label: "Oficina Norte",
            date: "2026-11-27",
            quantity: 100,
            unitPrice: "2",
            amount: "200",
          },
        ],
      };
    }
    if (path.startsWith("dashboard?"))
      return [
        {
          kind: "sale",
          sourceId: "sale",
          orderId: null,
          recordId: "sale",
          label: "Confirmada",
          date: "2026-11-23",
          quantity: "10",
          unit: "kits",
        },
        {
          kind: "purchase",
          sourceId: "reversal",
          orderId: null,
          recordId: "purchase",
          label: "Estorno",
          date: "2026-11-24T01:00:00Z",
          quantity: "-285.50",
          unit: "R$",
        },
      ];
    if (path.endsWith("stages"))
      return {
        asOf,
        rows: [
          { stage: "Embalagem", product: true, cardCount: 1, quantity: "2" },
          { stage: null, cardCount: 1, quantity: "2" },
        ],
      };
    return read(path);
  });
  const { navigate: open } = renderWithPlant(<ShiftDashboard />, { api, actions: [...actions, "purchases.read"] });
  const sales = screen.getByRole("region", { name: "Valor das vendas expedidas" });
  fireEvent.click((await within(sales).findAllByRole("button", { name: "Vila", hidden: true }))[1]);
  expect(open).toHaveBeenCalledWith({ page: "sales", saleId: "sale", dispatchId: "ship" });
  const service = screen.getByRole("region", { name: "Valor liberado a terceiros" });
  failed = false;
  fireEvent.click(await within(service).findByRole("button", { name: "Tentar novamente" }));
  fireEvent.click(await within(service).findByRole("button", { name: "Oficina Norte", hidden: true }));
  expect(open).toHaveBeenCalledWith({ page: "outsourcing", lotId: "ext" });
  fireEvent.click(screen.getByRole("button", { name: "Abrir compra", hidden: true }));
  expect(open).toHaveBeenCalledWith({ page: "purchases", purchaseId: "purchase" });
  fireEvent.click(screen.getByRole("button", { name: "Abrir venda", hidden: true }));
  expect(open).toHaveBeenCalledWith({ page: "sales", saleId: "sale" });
  fireEvent.click(screen.getByRole("button", { name: "Concluídas" }));
  expect(open).toHaveBeenCalledWith({ page: "kanban", stage: "#finished" });
  fireEvent.click(screen.getByRole("button", { name: "Embalagem (produto)" }));
  expect(open).toHaveBeenCalledWith({ page: "kanban", stage: "#product:Embalagem" });
});

test("reconsulta no foco e durante o turno e interrompe ao sair do painel", async () => {
  vi.useFakeTimers();
  try {
    const api = vi.fn(async (path: string) => read(path));
    const view = renderWithPlant(<ShiftDashboard />, { api, actions: ["production.read"] });
    await act(async () => {
      window.dispatchEvent(new Event("focus"));
    });
    const count = api.mock.calls.length;
    await act(async () => {
      await vi.advanceTimersByTimeAsync(30000);
    });
    expect(api.mock.calls.length).toBeGreaterThan(count);
    view.unmount();
    const after = api.mock.calls.length;
    await vi.advanceTimersByTimeAsync(30000);
    expect(api.mock.calls).toHaveLength(after);
  } finally {
    vi.useRealTimers();
  }
});

test("a quinzena relê sozinha na meia-noite da fábrica, sem aguardar outra movimentação", async () => {
  vi.useFakeTimers();
  try {
    let first = true;
    const api = vi.fn(async (path: string) => {
      if (!path.endsWith("/fortnight")) return path.includes("/current/") ? { asOf, rows: [] } : [];
      if (!first) return fortnightView({ asOf: "2026-12-22T03:00:00Z", from: "2026-12-08", until: "2026-12-22" });
      first = false;
      return fortnightView({ materials: [wood], asOf: "2026-12-22T02:59:58Z" });
    });
    renderWithPlant(<ShiftDashboard />, { api, actions: ["planning.read", "stock.read"] });
    await act(async () => {});
    expect(screen.getByText("Placa MDF")).toBeTruthy();
    await act(async () => {
      await vi.advanceTimersByTimeAsync(2001);
    });
    const materials = within(screen.getByRole("region", { name: "Matéria-prima" }));
    expect(materials.getByText("Sem venda, uso nem pedido nesta quinzena.")).toBeTruthy();
    expect(screen.getByText("08/12 a 22/12")).toBeTruthy();
    expect(api.mock.calls.filter(([p]) => p.endsWith("/fortnight"))).toHaveLength(2);
  } finally {
    vi.useRealTimers();
  }
});

/** Auditoria de UI, item 81: o saldo negativo da etapa diz o motivo e leva aos cartões dela. */
test("a etapa com saldo negativo tem a cor de falta e o motivo", async () => {
  const rows = [
    { stage: "montagem", product: true, cardCount: 1, quantity: "-2" },
    { stage: "Corte", cardCount: 1, quantity: "4" },
  ];
  const api = vi.fn(async (path: string) => (path.endsWith("/stages") ? { asOf, rows } : []));
  const { navigate } = renderWithPlant(<ShiftDashboard />, { api, actions: ["production.read"] });
  const reason = await screen.findByText("apontado além do disponível");
  expect(reason.parentElement?.className).toBe("is-short");
  expect(reason.parentElement?.textContent).toContain("-2");
  expect(screen.getAllByText("apontado além do disponível")).toHaveLength(1);
  fireEvent.click(screen.getByRole("button", { name: "Montagem (produto)" }));
  expect(navigate).toHaveBeenCalledWith({ page: "kanban", stage: "#product:montagem" });
});

test("etapas que só diferem na maiúscula viram uma linha, com a soma; peça e produto continuam separados", async () => {
  const rows = [
    { stage: "pintura", cardCount: 1, quantity: "13835058042397261827" },
    { stage: "Corte", cardCount: 1, quantity: "4" },
    { stage: "Pintura", cardCount: 2, quantity: "3" },
    { stage: "Pintura", product: true, cardCount: 1, quantity: "5" },
    { stage: null, cardCount: 3, quantity: "6" },
  ];
  const api = vi.fn(async (path: string) => (path.endsWith("/stages") ? { asOf, rows } : []));
  const { navigate } = renderWithPlant(<ShiftDashboard />, { api, actions: ["production.read"] });
  const stages = await screen.findByRole("region", { name: "Produção por etapa" });
  await within(stages).findByRole("button", { name: "Pintura" });
  const lines = within(stages)
    .getAllByRole("row")
    .slice(1)
    .map((row) =>
      within(row)
        .getAllByRole("cell")
        .map((cell) => cell.textContent),
    );
  expect(lines).toEqual([
    ["Pintura", "3", "13.835.058.042.397.261.830"],
    ["Corte", "1", "4"],
    ["Pintura (produto)", "1", "5"],
    ["Concluídas", "3", "6"],
  ]);
  fireEvent.click(within(stages).getByRole("button", { name: "Pintura" }));
  expect(navigate).toHaveBeenCalledWith({ page: "kanban", stage: "pintura" });
});

test("a capacidade sem nenhum produto pronto diz isso e guarda os zerados num grupo", async () => {
  const rows = [{ productId: "a", productName: "Vila", version: 1, kits: 0, limitingParts: ["Casinha"] }];
  const api = vi.fn(async (path: string) => (path.endsWith("/assembly") ? { asOf, rows } : []));
  renderWithPlant(<ShiftDashboard />, { api, actions: ["planning.read"] });
  expect(await screen.findByText("Nenhum produto dá para montar com o estoque livre.")).toBeTruthy();
  expect(screen.getByText("Sem peças para montar · 1 produto").closest("details")?.open).toBe(false);
  expect(screen.queryByText(/Versões antigas/)).toBeNull();
  // Uma hora só na tela, ao lado de "Atualizar" (item 22).
  expect(await screen.findAllByText(/^Atualizado às/)).toHaveLength(1);
});
