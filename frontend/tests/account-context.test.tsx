import React from "react";
import { act, cleanup, fireEvent, render, screen, waitFor } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { AppShell } from "../packages/app/src/AppShell";
import { keepPlant } from "../packages/app/src/plantPreference";
import { ApiError } from "../packages/shared/src/api/http";
import { settled } from "./support/settled";

const plant = {
  id: "eduk",
  name: "Fábrica",
  groupName: "Mundo Eduk",
  actions: ["engineering.read", "stock.read"],
  sectors: [],
};

/**
 * Revisão final do PR #44: uma releitura do contexto retida no caminho (a do foco, no Docker do Windows) não pode travar as
 * seguintes. Cada releitura expira no intervalo da conferência, e a próxima volta a consultar.
 */
test("a releitura do contexto que não responde expira e a seguinte volta a valer", async () => {
  const timeouts: AbortController[] = [];
  vi.spyOn(AbortSignal, "timeout").mockImplementation(() => {
    const expiring = new AbortController();
    timeouts.push(expiring);
    return expiring.signal;
  });
  let reads = 0;
  vi.stubGlobal(
    "fetch",
    vi.fn((path: string, init: RequestInit) => {
      if (path !== "/api/me/context") return Promise.resolve(new Response("[]"));
      if (++reads > 1) return Promise.resolve(new Response(JSON.stringify({ accountId: "a", units: [plant] })));
      // A primeira fica retida: só termina quando o pedido é abortado.
      return new Promise((_, reject) => init.signal?.addEventListener("abort", () => reject(init.signal?.reason)));
    }),
  );
  render(<AppShell token={async () => "jwt"} logout={() => {}} />);
  await waitFor(() => expect(reads).toBe(1));
  act(() => window.dispatchEvent(new Event("focus")));
  expect(reads).toBe(1);
  await act(async () => timeouts[0].abort(new DOMException("tempo esgotado", "TimeoutError")));
  await act(async () => window.dispatchEvent(new Event("focus")));
  expect(await screen.findByRole("button", { name: "Engenharia" })).toBeTruthy();
  expect(screen.queryByRole("alert")).toBeNull();
  expect(reads).toBe(2);
  await settled();
});

/**
 * Varredura V01: criar ou excluir um setor muda só a lista de setores da unidade. A lista nova chega pela sessão sem
 * remontar a unidade, então o que a pessoa escolheu ou digitou fica; só a revisão do acesso (ou, sem ela, as ações) remonta.
 */
test.each([
  ["com a revisão do servidor", { accessRevision: "r1" }, { accessRevision: "r2" }],
  ["sem a revisão, pelas ações", {}, { actions: ["team.read", "stock.read"] }],
])("um setor novo chega à tela sem remontar a unidade (%s)", async (_, revision, changed) => {
  const corte = { id: "corte", name: "Corte" };
  const pintura = { id: "pintura", name: "Pintura" };
  let unit: Record<string, unknown> = { ...plant, actions: ["team.read"], sectors: [corte, pintura], ...revision };
  vi.stubGlobal(
    "fetch",
    vi.fn(async (path: string) =>
      path === "/api/me/context" ? Response.json({ accountId: "a", units: [unit] }) : Response.json([]),
    ),
  );
  render(<AppShell token={async () => "jwt"} logout={() => {}} />);
  const sector = (await screen.findByLabelText("Setor")) as HTMLSelectElement;
  fireEvent.change(sector, { target: { value: "pintura" } });
  unit = { ...unit, sectors: [corte, { id: "costura", name: "Costura" }, pintura] };
  await act(async () => window.dispatchEvent(new Event("focus")));
  await screen.findByRole("option", { name: "Costura" });
  expect((screen.getByLabelText("Setor") as HTMLSelectElement).value).toBe("pintura");
  unit = { ...unit, ...changed };
  await act(async () => window.dispatchEvent(new Event("focus")));
  await waitFor(() => expect((screen.getByLabelText("Setor") as HTMLSelectElement).value).toBe(""));
  cleanup();
  vi.unstubAllGlobals();
  await settled();
});

/**
 * Dia na fábrica, A2-18: sem rede, a releitura do contexto falha com "Failed to fetch". A unidade continua na tela (o que
 * a pessoa escolheu ou digitou fica) e, quando a rede volta, nada remonta. Sem contexto nenhum, o aviso é em português.
 */
test("sem rede, a releitura do contexto mantém a unidade na tela e o primeiro acesso avisa em português", async () => {
  let online = true;
  const corte = { id: "corte", name: "Corte" };
  const pintura = { id: "pintura", name: "Pintura" };
  const unit = { ...plant, actions: ["team.read"], sectors: [corte, pintura] };
  vi.stubGlobal(
    "fetch",
    vi.fn(async (path: string) => {
      if (!online) throw new TypeError("Failed to fetch");
      return path === "/api/me/context" ? Response.json({ accountId: "a", units: [unit] }) : Response.json([]);
    }),
  );
  render(<AppShell token={async () => "jwt"} logout={() => {}} />);
  fireEvent.change(await screen.findByLabelText("Setor"), { target: { value: "pintura" } });
  online = false;
  await act(async () => window.dispatchEvent(new Event("focus")));
  expect(screen.queryByText("Failed to fetch")).toBeNull();
  expect((screen.getByLabelText("Setor") as HTMLSelectElement).value).toBe("pintura");
  online = true;
  await act(async () => window.dispatchEvent(new Event("focus")));
  expect((screen.getByLabelText("Setor") as HTMLSelectElement).value).toBe("pintura");
  cleanup();
  online = false;
  render(<AppShell token={async () => "jwt"} logout={() => {}} />);
  expect(
    await screen.findByRole("heading", {
      name: "Sem conexão com o servidor. A tela volta sozinha quando a rede voltar.",
    }),
  ).toBeTruthy();
  expect(screen.queryByText("Failed to fetch")).toBeNull();
  cleanup();
  vi.unstubAllGlobals();
  await settled();
});

/** A renovação do login caiu com a rede: a sessão ainda vale, e a unidade aberta fica com o que a pessoa escolheu. */
test("a renovação do login que falha por rede mantém a tela, avisa e volta sozinha; a sessão acabada tira a tela", async () => {
  const corte = { id: "corte", name: "Corte" };
  const pintura = { id: "pintura", name: "Pintura" };
  const unit = { ...plant, actions: ["team.read"], sectors: [corte, pintura] };
  vi.stubGlobal(
    "fetch",
    vi.fn(async (path: string) =>
      path === "/api/me/context" ? Response.json({ accountId: "a", units: [unit] }) : Response.json([]),
    ),
  );
  let failure: Error | null = null;
  const token = async () => {
    if (failure) throw failure;
    return "jwt";
  };
  const focus = () => act(async () => window.dispatchEvent(new Event("focus")));
  const sector = () => screen.getByLabelText("Setor") as HTMLSelectElement;
  render(<AppShell token={token} logout={() => {}} />);
  fireEvent.change(await screen.findByLabelText("Setor"), { target: { value: "pintura" } });
  const notice = "Sem conexão com o servidor. O que você digitou continua na tela.";
  expect(screen.queryByText(notice)).toBeNull();
  failure = new Error("rede");
  await focus();
  expect(sector().value).toBe("pintura");
  expect(screen.getByText(notice)).toBeTruthy();
  failure = null;
  await focus();
  expect(sector().value).toBe("pintura");
  expect(screen.queryByText(notice)).toBeNull();
  failure = new ApiError(401);
  await focus();
  expect(await screen.findByRole("heading", { name: "Entre novamente." })).toBeTruthy();
  expect(screen.queryByLabelText("Setor")).toBeNull();
  await settled();
});

/** Unidades com a tela de Equipe, para a escolha do setor valer como o que a pessoa preencheu (ADR 0040). */
const unitsWithSectors = () =>
  ["a", "b", "c"].map((id) => ({
    ...plant,
    id,
    name: "Unidade " + id,
    actions: ["team.read"],
    sectors: [
      { id: "corte", name: "Corte" },
      { id: "pintura", name: "Pintura" },
    ],
  }));

async function openUnit(units: () => unknown[]) {
  localStorage.clear();
  vi.stubGlobal(
    "fetch",
    vi.fn(async (path: string) =>
      path === "/api/me/context" ? Response.json({ accountId: "a", units: units() }) : Response.json([]),
    ),
  );
  render(<AppShell token={async () => "jwt"} logout={() => {}} />);
  fireEvent.click(await screen.findByRole("button", { name: "Unidade a" }));
  fireEvent.change(await screen.findByLabelText("Setor"), { target: { value: "pintura" } });
}

test("keeps the unit chosen in this tab when another tab chooses a different one", async () => {
  const units = unitsWithSectors();
  await openUnit(() => units);
  localStorage.setItem("erp.plant.a", "b");
  await act(async () => window.dispatchEvent(new Event("focus")));
  expect((screen.getByLabelText("Trocar unidade") as HTMLSelectElement).value).toBe("a");
  expect((screen.getByLabelText("Setor") as HTMLSelectElement).value).toBe("pintura");
  cleanup();
  vi.unstubAllGlobals();
  await settled();
});

test("keeps the unit of this tab after a reload when another tab chose a different one", async () => {
  const units = unitsWithSectors();
  await openUnit(() => units);
  localStorage.setItem("erp.plant.a", "b");
  await settled();
  cleanup();
  render(<AppShell token={async () => "jwt"} logout={() => {}} />);
  expect(((await screen.findByLabelText("Trocar unidade")) as HTMLSelectElement).value).toBe("a");
  cleanup();
  vi.unstubAllGlobals();
  await settled();
});

test("does not keep in the tab a unit outside the released list", () => {
  keepPlant("a", [{ id: "a" }, { id: "b" }], "c");
  expect(sessionStorage.getItem("erp.plant.a")).toBeNull();
});

test("opens the only unit left when the server revokes the others", async () => {
  let units = unitsWithSectors();
  await openUnit(() => units);
  units = units.slice(2);
  await act(async () => window.dispatchEvent(new Event("focus")));
  expect(await screen.findByText("Unidade c")).toBeTruthy();
  expect(screen.queryByLabelText("Trocar unidade")).toBeNull();
  cleanup();
  vi.unstubAllGlobals();
  await settled();
});

test("leaves the unit when the server no longer releases it", async () => {
  let units = unitsWithSectors();
  await openUnit(() => units);
  units = units.slice(1);
  await act(async () => window.dispatchEvent(new Event("focus")));
  expect(await screen.findByRole("heading", { name: "Escolha uma unidade" })).toBeTruthy();
  expect(screen.queryByLabelText("Setor")).toBeNull();
  cleanup();
  vi.unstubAllGlobals();
  await settled();
});
