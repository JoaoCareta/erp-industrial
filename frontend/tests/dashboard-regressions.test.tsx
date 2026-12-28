import React from "react";
import { act, fireEvent, render, screen, waitFor, within } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { fortnightItem, fortnightView } from "./support/fortnight";
import { AppShell } from "../packages/app/src/AppShell";
import { ShiftDashboard } from "../packages/dashboard/src";
import { PeriodEvents } from "../packages/dashboard/src/components/PeriodEvents";
import { ApiError } from "../packages/shared/src/api/http";
import { renderWithPlant } from "./support/renderWithPlant";
import { checkNotNull } from "./support/checkNotNull";
import { settled } from "./support/settled";

/** O texto inteiro do elemento: o valor que muda ao vivo fica num elemento dentro dele. */
const plain = (element: Element) => (element.textContent ?? "").replace(/\s+/g, " ");
const whole = (text: string) => (_: string, element: Element | null) =>
  !!element && plain(element) === text && [...element.children].every((child) => plain(child) !== text);

function deferred<T>() {
  let resolve!: (result: T) => void;
  const promise = new Promise<T>((done) => {
    resolve = done;
  });
  return { promise, resolve };
}

test("a resposta negada da fábrica anterior preserva o painel e os valores da fábrica selecionada", async () => {
  const revoked = deferred<Response>();
  const context = {
    accountId: "regional",
    units: ["Birigui", "Araçatuba"].map((name, index) => ({
      id: String(index + 1),
      groupName: "Grupo",
      name,
      sectors: [],
      actions: ["dashboard.read", "dashboard.management", "sales.read"],
    })),
  };
  const fetch = vi.fn(async (url: string) => {
    if (url.endsWith("/me/context")) return Response.json(context);
    if (url.includes("/units/1/dashboard/management/sales?")) return revoked.promise;
    if (url.includes("/units/2/dashboard/management/sales?")) return Response.json({ total: "125", entries: [] });
    if (url.endsWith("/dashboard/changes")) return new Promise<Response>(() => {});
    if (url.includes("/dashboard?")) return Response.json([]);
    throw Error(url);
  });
  vi.stubGlobal("fetch", fetch);
  render(<AppShell token={async () => "regional"} logout={() => {}} />);

  const unitNames: Record<string, string> = { "1": "Birigui", "2": "Araçatuba" };
  async function showDashboard(unit: string) {
    const first = screen.queryByLabelText("Trocar unidade") === null;
    if (first) fireEvent.click(await screen.findByRole("button", { name: unitNames[unit] }));
    else fireEvent.change(screen.getByLabelText("Trocar unidade"), { target: { value: unit } });
  }
  await showDashboard("1");
  await waitFor(() =>
    expect(fetch.mock.calls.some(([url]) => url.includes("/units/1/dashboard/management/sales?"))).toBe(true),
  );
  await showDashboard("2");
  await screen.findByText(whole("Total líquido · R$ 125,00"));

  await act(async () => {
    revoked.resolve(new Response(null, { status: 403 }));
  });
  expect(screen.getByRole("heading", { name: "Painel do turno" })).toBeTruthy();
  expect((screen.getByLabelText("Trocar unidade") as HTMLSelectElement).value).toBe("2");
  expect(screen.getByText(whole("Total líquido · R$ 125,00"))).toBeTruthy();
  await settled();
});

test("o painel usa o dia da fábrica e descarta valores e movimentos de um período anterior", async () => {
  vi.useFakeTimers();
  vi.setSystemTime(new Date("2026-11-29T03:30:00Z"));
  const oldMovements = deferred<unknown[]>();
  const oldSales = deferred<{ total: string; entries: unknown[] }>();
  const movement = (id: string, quantity: string) => ({
    kind: "sale",
    sourceId: id,
    recordId: id,
    orderId: null,
    label: id,
    date: "2026-11-28",
    quantity,
    unit: "kits",
  });
  const api = vi.fn(async (path: string) => {
    if (path === "dashboard/changes") return new Promise(() => {});
    const sales = path.startsWith("dashboard/management/sales?");
    if (path.endsWith("from=2026-11-28&until=2026-11-28")) {
      return sales ? oldSales.promise : oldMovements.promise;
    }
    if (path.endsWith("from=2026-11-27&until=2026-11-28")) {
      return sales ? { total: "320", entries: [] } : [movement("venda-do-período", "8")];
    }
    throw Error(path);
  });
  const { navigate: open } = renderWithPlant(<ShiftDashboard />, {
    api,
    actions: ["sales.read", "dashboard.management"],
    timeZone: "America/Manaus",
  });
  const start = screen.getByLabelText("Início do período") as HTMLInputElement;
  expect(start.value).toBe("2026-11-28");
  expect((screen.getByLabelText("Fim do período") as HTMLInputElement).value).toBe("2026-11-28");
  expect(api.mock.calls.map(([path]) => path)).toEqual(
    expect.arrayContaining([
      "dashboard?from=2026-11-28&until=2026-11-28",
      "dashboard/management/sales?from=2026-11-28&until=2026-11-28",
    ]),
  );

  await act(async () => {
    fireEvent.change(start, { target: { value: "2026-11-27" } });
  });
  expect(screen.getByText(whole("Total líquido · R$ 320,00"))).toBeTruthy();
  await act(async () => {
    oldMovements.resolve([movement("venda-antiga", "2")]);
    oldSales.resolve({ total: "80", entries: [] });
  });
  expect(screen.getByText(whole("Total líquido · R$ 320,00"))).toBeTruthy();
  fireEvent.click(screen.getByText(whole("Produtos vendidos · 8 · data da venda")));
  fireEvent.click(screen.getByRole("button", { name: "Abrir venda" }));
  expect(open).toHaveBeenCalledWith({ page: "sales", saleId: "venda-do-período" });
});

test("preenchimento automático aplica as duas datas e mantém o período ao atualizar", async () => {
  const api = vi.fn<(path: string) => Promise<unknown[]>>(async () => []);
  // Com algum movimento liberado: sem nenhum, o período nem mostra as datas (Dia na fábrica, A1-44).
  renderWithPlant(<ShiftDashboard />, { api, actions: ["purchases.read"] });
  for (const [label, value] of [
    ["Início do período", "2026-01-01"],
    ["Fim do período", "2026-01-31"],
  ]) {
    const field = screen.getByLabelText(label) as HTMLInputElement;
    await act(async () => {
      field.value = value;
      fireEvent.input(field);
      fireEvent.change(field);
    });
  }
  const query = "dashboard?from=2026-01-01&until=2026-01-31";
  const reads = () => api.mock.calls.filter(([path]) => path === query).length;
  expect(reads()).toBe(1);
  await act(async () => {
    fireEvent.click(screen.getByText("Atualizar"));
  });
  expect(reads()).toBe(2);
});

test("uma atualização do material substitui o vencimento anterior e cancela a consulta ao sair do painel", async () => {
  vi.useFakeTimers();
  const row = fortnightItem({ id: "plate", name: "Placa", unit: "PL", free: "20", total: "25" });
  const materials = vi
    .fn()
    .mockResolvedValueOnce(
      fortnightView({ asOf: "2026-11-28T15:00:00Z", expiresAt: "2026-11-28T15:00:02Z", materials: [row] }),
    )
    .mockResolvedValueOnce(
      fortnightView({ asOf: "2026-11-28T15:00:01Z", expiresAt: "2026-11-28T15:00:06Z", materials: [row] }),
    )
    .mockResolvedValueOnce(
      fortnightView({
        asOf: "2026-11-28T15:00:06Z",
        expiresAt: "2026-11-28T15:00:08Z",
        materials: [{ ...row, name: "Chapa", id: "sheet" }],
      }),
    );
  const api = async (path: string) => {
    if (path.endsWith("/fortnight")) return materials();
    if (path.endsWith("/assembly") || path.endsWith("/stock-alerts")) return { asOf: "2026-11-28T15:00:00Z", rows: [] };
    if (path === "dashboard/changes") return new Promise(() => {});
    return [];
  };
  const panel = renderWithPlant(<ShiftDashboard />, { api, actions: ["stock.read", "planning.read"] });
  await act(async () => {});
  const alerts = within(screen.getByRole("region", { name: "Matéria-prima" }));
  await act(async () => {
    await vi.advanceTimersByTimeAsync(1000);
  });
  expect(alerts.getByRole("button", { name: "Placa", hidden: true })).toBeTruthy();
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name: "Atualizar" }));
  });
  await act(async () => {
    await vi.advanceTimersByTimeAsync(1001);
  });
  expect(materials).toHaveBeenCalledTimes(2);
  expect(alerts.getByRole("button", { name: "Placa", hidden: true })).toBeTruthy();
  await act(async () => {
    await vi.advanceTimersByTimeAsync(4000);
  });
  expect(materials).toHaveBeenCalledTimes(3);
  expect(alerts.queryByRole("button", { name: "Placa", hidden: true })).toBeNull();
  expect(alerts.getByRole("button", { name: "Chapa", hidden: true })).toBeTruthy();
  panel.unmount();
  await act(async () => {
    await vi.advanceTimersByTimeAsync(3000);
  });
  expect(materials).toHaveBeenCalledTimes(3);
});

const periodEvent = (kind: string, quantity: string, unit: string, date = "2026-12-10T13:00:00Z") => ({
  kind,
  sourceId: kind + quantity,
  recordId: kind + quantity,
  orderId: kind === "sale" || kind === "purchase" ? null : "os",
  label: "Casinha",
  date,
  quantity,
  unit,
});

/** Varredura V08: a venda cancelada fica fora de "Produtos vendidos", e o texto do grupo diz isso. */
test("o grupo Kits vendidos diz que a venda cancelada fica de fora", () => {
  const view = renderWithPlant(<PeriodEvents events={[periodEvent("sale", "2", "kits", "2026-12-10")]} />, {
    api: vi.fn(),
    actions: ["sales.read"],
  });
  fireEvent.click(screen.getByText(whole("Produtos vendidos · 2 · data da venda")));
  expect(
    screen.getByText("Quantidade dos pedidos pela data da venda registrada; a venda cancelada fica de fora."),
  ).toBeTruthy();
  expect(screen.queryByText(/inclusive pedidos cancelados/)).toBeNull();
  view.unmount();
});

/** Varredura V12: o Painel mostra a data civil e o valor das compras como a tela mostra o resto. */
test("os movimentos mostram a data no formato do Brasil e a compra em reais", () => {
  const view = renderWithPlant(
    <PeriodEvents
      events={[
        periodEvent("purchase", "3.00", "R$", "2026-12-10"),
        periodEvent("purchase", "-1234.5", "R$", "2026-12-11"),
      ]}
    />,
    { api: vi.fn(), actions: ["purchases.read"] },
  );
  const purchases = checkNotNull(screen.getByText(/^Compras líquidas/).closest("details"), "grupo de compras");
  expect(within(purchases).getByText("10/12/2026")).toBeTruthy();
  expect(within(purchases).getByText(/Casinha · R\$ 3,00/)).toBeTruthy();
  expect(within(purchases).getByText(/Casinha · -R\$ 1\.234,50/)).toBeTruthy();
  expect(within(purchases).queryByText(/2026-12-10|3\.00 R\$/)).toBeNull();
  view.unmount();
});

/** Varredura V17: o movimento de uma unidade fala no singular, inclusive o estorno de uma. */
test("os movimentos de um kit e de uma peça falam no singular", () => {
  const view = renderWithPlant(
    <PeriodEvents
      events={[
        periodEvent("finished", "1", "kits"),
        periodEvent("finished", "-1", "kits"),
        periodEvent("finished", "1200", "kits"),
        periodEvent("stage", "1", "peças"),
        periodEvent("stage", "2", "peças"),
        periodEvent("order", "1", "OS"),
      ]}
    />,
    { api: vi.fn(), actions: ["production.read"] },
  );
  for (const text of [
    "Casinha · 1\u00a0unidade",
    "Casinha · -1\u00a0unidade",
    "Casinha · 1.200\u00a0unidades",
    "Casinha · 1\u00a0peça",
    "Casinha · 2\u00a0peças",
  ]) {
    const row = (_: string, node: Element | null) =>
      node?.tagName === "LI" && node.textContent?.endsWith(text + "Abrir OS");
    expect(screen.getByText(row)).toBeTruthy();
  }
  expect(screen.queryByText(/1 unidades|1 peças/)).toBeNull();
  view.unmount();
});

/** Varredura V02: o período que o servidor recusa mostra o motivo junto das datas, e o painel fica de pé. */
/** Terceiro dia, T1-14: o período recusado marca as duas datas, como em Compras, e a Gestão diz o que espera. */
test("o período recusado marca as datas, e a Gestão diz que espera um período válido", async () => {
  const api = vi.fn(async (path: string) => {
    if (path === "dashboard/changes") return new Promise(() => {});
    if (path === "dashboard/current/fortnight") return fortnightView();
    if (path.startsWith("dashboard/current/")) return { asOf: "2026-11-28T15:00:00Z", rows: [] };
    if (path.startsWith("dashboard/management/")) return { total: "0", entries: [] };
    return [];
  });
  const view = renderWithPlant(<ShiftDashboard />, { api, actions: ["sales.read", "dashboard.management"] });
  const dates = [screen.getByLabelText("Início do período"), screen.getByLabelText("Fim do período")];
  expect(await screen.findByRole("heading", { name: "Gestão" })).toBeTruthy();
  expect(dates.map((date) => date.getAttribute("aria-invalid"))).toEqual(["false", "false"]);
  await act(async () => {
    fireEvent.change(dates[0], { target: { value: "2099-12-13" } });
  });
  expect(screen.getByText("A data final vem antes da inicial.")).toBeTruthy();
  expect(dates.map((date) => date.getAttribute("aria-invalid"))).toEqual(["true", "true"]);
  expect(screen.getByRole("heading", { name: "Gestão" })).toBeTruthy();
  expect(screen.getByText("Os indicadores da Gestão aguardam um período válido.")).toBeTruthy();
  view.unmount();
});

test("o período recusado mostra o motivo do servidor junto das datas", async () => {
  const reason = "Informe um período entre 2000 e 2100.";
  const api = vi.fn(async (path: string) => {
    if (path === "dashboard/changes") return new Promise(() => {});
    if (path.includes("from=1999-01-01")) throw new ApiError(400, reason);
    if (path === "dashboard/current/fortnight") return fortnightView();
    if (path.startsWith("dashboard/current/")) return { asOf: "2026-11-28T15:00:00Z", rows: [] };
    if (path.startsWith("dashboard/management/")) return { total: "0", entries: [] };
    return [];
  });
  const view = renderWithPlant(<ShiftDashboard />, { api, actions: ["sales.read", "dashboard.management"] });
  const start = screen.getByLabelText("Início do período") as HTMLInputElement;
  fireEvent.change(screen.getByLabelText("Fim do período"), { target: { value: "1999-06-01" } });
  await act(async () => {
    fireEvent.change(start, { target: { value: "1999-01-01" } });
  });
  expect(await screen.findByRole("alert")).toHaveProperty("textContent", reason);
  expect(start.getAttribute("aria-invalid")).toBe("true");
  expect(screen.queryByText("Falha ao atualizar os movimentos do período.")).toBeNull();
  expect(screen.queryByRole("button", { name: "Tentar novamente" })).toBeNull();
  expect(screen.getByRole("heading", { name: "Movimentos do período" })).toBeTruthy();
  await act(async () => {
    fireEvent.change(start, { target: { value: "1999-05-01" } });
  });
  expect(start.value).toBe("1999-05-01");
  view.unmount();
});
