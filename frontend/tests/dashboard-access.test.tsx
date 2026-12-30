import React from "react";
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { fortnightView } from "./support/fortnight";
import { AppShell as Workspace } from "../packages/app/src/AppShell";
import { ShiftDashboard } from "../packages/dashboard/src";
import type { ApiClient } from "../packages/shared/src/api/http";
import { PlantSessionContext, type Action, type PlantSession } from "../packages/shared/src/session/PlantSession";
import { settled } from "./support/settled";

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  localStorage.clear();
});

test("uma sessão aberta recebe e perde módulos e campos quando o administrador altera as permissões", async () => {
  let revision = 0;
  const token = vi.fn(async () => "sessao-do-operador");
  vi.stubGlobal(
    "fetch",
    vi.fn(async (path: string) => {
      if (path.endsWith("me/context"))
        return Response.json({
          accountId: "maria",
          units: [
            {
              id: "f",
              name: "Fábrica",
              groupName: "Grupo",
              managed: true,
              accessRevision: String(revision),
              actions: revision === 0 || revision === 4 ? [] : ["team.open"],
              sectors: [{ id: "p", name: "Pintura" }],
            },
          ],
        });
      return Response.json(revision === 2 ? [{ id: "a", name: "Pessoa autorizada", role: "Pintora" }] : []);
    }),
  );
  render(<Workspace token={token} logout={() => {}} />);
  await screen.findByRole("heading", { name: "Nenhum módulo liberado" });
  function apply(value: number) {
    revision = value;
    fireEvent.focus(window);
  }
  apply(1);
  await screen.findByText("Nenhuma pessoa nos setores");
  apply(2);
  await screen.findByText("Pessoa autorizada");
  apply(3);
  await screen.findByText("Nenhuma pessoa nos setores");
  expect(screen.queryByText("Pessoa autorizada")).toBeNull();
  apply(4);
  await screen.findByRole("heading", { name: "Nenhum módulo liberado" });
  expect(screen.queryByRole("heading", { name: "Pessoas do setor" })).toBeNull();
  await settled();
});

test("painel acompanha concessões de módulo, setor e valores financeiros", async () => {
  const api = vi.fn(async (path: string) => {
    if (path === "dashboard/current/fortnight") return fortnightView();
    if (path.startsWith("dashboard/current/")) return { asOf: "2026-11-28T18:00:00Z", rows: [] };
    if (path.startsWith("dashboard/management/")) return { total: "0", entries: [] };
    if (path === "dashboard/changes") return new Promise(() => {});
    return [];
  });
  const session = (actions: Action[]): PlantSession => ({
    plant: { id: "f", name: "Fábrica", groupName: "Grupo", actions, sectors: [], managed: true, accessRevision: "1" },
    accountId: "maria",
    api: api as unknown as ApiClient,
    navigate: vi.fn(),
  });
  const view = (actions: Action[]) => (
    <PlantSessionContext value={session(actions)}>
      <ShiftDashboard />
    </PlantSessionContext>
  );
  const { rerender } = render(view(["board.open"]));
  await screen.findByText(/Peças apontadas nas etapas/);
  expect(screen.queryByText(/Compras líquidas/)).toBeNull();
  expect(api.mock.calls.some(([path]) => path.includes("changes"))).toBe(false);
  const general: Action[] = [
    "dashboard.unit",
    "dashboard.management",
    "board.open",
    "orders.unit",
    "sales.read",
    "sales.unit",
    "purchases.unit",
    "planning.unit",
    "stock.unit",
    "outsourcing.read",
    "outsourcing.unit",
  ];
  rerender(view(general));
  await screen.findByText(/Ordens criadas/);
  expect(screen.queryByRole("heading", { name: "Gestão" })).toBeNull();
  rerender(view([...general, "dashboard.data.prices", "dashboard.data.costs"]));
  await screen.findByText(/Compras líquidas/);
  for (const key of ["outsourcing", "sales"])
    await waitFor(() => expect(api.mock.calls.some(([path]) => path.includes("management/" + key))).toBe(true));
  rerender(view([]));
  expect(screen.queryByRole("heading", { name: "Gestão" })).toBeNull();
  expect(screen.queryByText(/Compras líquidas/)).toBeNull();
});

test("sem nenhum movimento liberado, o painel avisa no lugar das datas e não consulta os movimentos", async () => {
  const api = vi.fn(async (path: string) => {
    if (path === "dashboard/current/fortnight") return fortnightView();
    if (path.startsWith("dashboard/current/")) return { asOf: "2026-11-28T18:00:00Z", rows: [] };
    if (path === "dashboard/changes") return new Promise(() => {});
    return [];
  });
  const actions: Action[] = ["dashboard.unit", "purchases.unit", "purchases.write.unit", "planning.unit", "stock.unit"];
  render(
    <PlantSessionContext
      value={{
        plant: {
          id: "f",
          name: "Fábrica",
          groupName: "Grupo",
          actions,
          sectors: [],
          managed: true,
          accessRevision: "1",
        },
        accountId: "carla",
        api: api as unknown as ApiClient,
        navigate: vi.fn(),
      }}
    >
      <ShiftDashboard />
    </PlantSessionContext>,
  );
  // Dia na fábrica, A1-44: antes, só as datas e o fuso, sem nada embaixo.
  expect(await screen.findByText(/^Nenhum movimento do período está liberado para o seu perfil\./)).toBeTruthy();
  expect(screen.queryByLabelText("Início do período")).toBeNull();
  expect(api.mock.calls.some(([path]) => path.startsWith("dashboard?"))).toBe(false);
});

test("trocar a fábrica ou revogar Gestão em sessão aberta retira os valores exibidos", async () => {
  let manager = true;
  const token = vi.fn(async () => "mesma-sessao");
  const base: Action[] = ["dashboard.read", "production.read"];
  const fetch = vi.fn(async (path: string) => {
    if (path.endsWith("/me/context"))
      return Response.json({
        accountId: "regional",
        units: [
          {
            id: "a",
            groupName: "Grupo",
            name: "Birigui",
            sectors: [],
            actions: manager ? [...base, "sales.read", "dashboard.management"] : base,
          },
          { id: "b", groupName: "Grupo", name: "Araçatuba", sectors: [], actions: base },
        ],
      });
    if (path.includes("management/sales"))
      return manager && path.includes("/units/a/")
        ? Response.json({ total: "320", entries: [] })
        : new Response(null, { status: 403 });
    if (path.endsWith("/current/stages")) return Response.json({ asOf: "2026-11-28T18:00:00Z", rows: [] });
    return Response.json([]);
  });
  vi.stubGlobal("fetch", fetch);
  render(<Workspace token={token} logout={() => {}} />);
  const unitNames: Record<string, string> = { a: "Birigui", b: "Araçatuba" };
  async function choose(unit: string) {
    const first = screen.queryByLabelText("Trocar unidade") === null;
    if (first) fireEvent.click(await screen.findByRole("button", { name: unitNames[unit] }));
    else fireEvent.change(screen.getByLabelText("Trocar unidade"), { target: { value: unit } });
    await screen.findByText("0 etapas com ordens liberadas.");
  }
  await choose("a");
  await screen.findByText(/R\$ 320,00/);
  await choose("b");
  expect(screen.queryByText(/R\$ 320,00/)).toBeNull();
  expect(fetch.mock.calls.some(([path]) => path.includes("/units/b/dashboard/management"))).toBe(false);
  await choose("a");
  await screen.findByText(/R\$ 320,00/);
  manager = false;
  fireEvent.click(screen.getByRole("button", { name: "Atualizar" }));
  await waitFor(() => expect(screen.queryByText(/R\$ 320,00/)).toBeNull());
  fireEvent.click(await screen.findByRole("button", { name: "Painel do turno" }));
  await screen.findByText("0 etapas com ordens liberadas.");
  expect(screen.queryByRole("heading", { name: "Gestão" })).toBeNull();
  await settled();
});
