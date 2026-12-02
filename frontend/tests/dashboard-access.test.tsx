import React from "react";
import { cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { AppShell as Workspace } from "../src/app/AppShell";

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  localStorage.clear();
});

test("trocar a fábrica ou revogar Gestão em sessão aberta retira os valores exibidos", async () => {
  let manager = true;
  const token = vi.fn(async () => "mesma-sessao");
  const base = ["dashboard.read", "production.read"];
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
  async function choose(unit: string) {
    fireEvent.change(await screen.findByLabelText("Trocar unidade"), { target: { value: unit } });
    fireEvent.click(await screen.findByRole("button", { name: "Painel do turno" }));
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
  fireEvent.click(screen.getByRole("button", { name: "Atualizar painel" }));
  await waitFor(() => expect(screen.queryByText(/R\$ 320,00/)).toBeNull());
  fireEvent.click(await screen.findByRole("button", { name: "Painel do turno" }));
  await screen.findByText("0 etapas com ordens liberadas.");
  expect(screen.queryByRole("heading", { name: "Gestão" })).toBeNull();
});
