import React from "react";
import { act, render, screen } from "@testing-library/react";
import { expect, test, vi } from "vitest";
import { AppShell } from "../packages/app/src/AppShell";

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
  await vi.waitFor(() => expect(reads).toBe(1));
  act(() => window.dispatchEvent(new Event("focus")));
  expect(reads).toBe(1);
  await act(async () => timeouts[0].abort(new DOMException("tempo esgotado", "TimeoutError")));
  await act(async () => window.dispatchEvent(new Event("focus")));
  expect(await screen.findByRole("button", { name: "Engenharia" })).toBeTruthy();
  expect(screen.queryByRole("alert")).toBeNull();
  expect(reads).toBe(2);
  vi.restoreAllMocks();
});
