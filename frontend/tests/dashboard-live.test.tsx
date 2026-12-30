import React from "react";
import { act, cleanup, fireEvent, renderHook, screen } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { ShiftDashboard } from "../packages/dashboard/src";
import { useDashboardChanges } from "../packages/dashboard/src/hooks/useDashboardChanges";
import { ApiError, type ApiClient } from "../packages/shared/src/api/http";
import { checkNotNull } from "./support/checkNotNull";
import { renderWithPlant } from "./support/renderWithPlant";

afterEach(() => {
  cleanup();
  vi.useRealTimers();
});
test("o cursor cobre alterações entre consultas, falha temporária e saída do posto", async () => {
  vi.useFakeTimers();
  const update = vi.fn();
  let revision = "one";
  let fail = false;
  let complete: ((value: unknown) => void) | undefined;
  const api = vi.fn(async (...[path]: [string, string?, unknown?, AbortSignal?]) => {
    if (fail) throw Error("Offline");
    if (path.endsWith("two"))
      return new Promise((resolve) => {
        complete = resolve;
      });
    return { revision };
  });
  const view = renderHook(() => useDashboardChanges(api as ApiClient, update));
  // O primeiro cursor só marca o ponto de partida: os blocos acabaram de ler (auditoria de UI, item 29).
  await act(async () => {});
  expect(update).not.toHaveBeenCalled();
  await act(async () => {
    await vi.advanceTimersByTimeAsync(250);
  });
  expect(update).not.toHaveBeenCalled();
  fail = true;
  await act(async () => {
    await vi.advanceTimersByTimeAsync(250);
  });
  fail = false;
  revision = "two";
  await act(async () => {
    await vi.advanceTimersByTimeAsync(3000);
  });
  await act(async () => {
    await vi.advanceTimersByTimeAsync(1000);
  });
  expect(update).toHaveBeenCalledTimes(1);
  const last = checkNotNull(api.mock.calls.at(-1), "última consulta");
  expect(last[0]).toBe("dashboard/changes?after=two");
  vi.spyOn(document, "visibilityState", "get").mockReturnValue("hidden");
  act(() => document.dispatchEvent(new Event("visibilitychange")));
  expect(last[3]?.aborted).toBe(true);
  await act(async () => {
    checkNotNull(complete, "consulta pendente")({ revision: "late" });
  });
  expect(update).toHaveBeenCalledTimes(1);
  vi.spyOn(document, "visibilityState", "get").mockReturnValue("visible");
  act(() => document.dispatchEvent(new Event("visibilitychange")));
  const active = checkNotNull(checkNotNull(api.mock.calls.at(-1), "consulta ativa")[3], "sinal da consulta ativa");
  view.unmount();
  expect(active.aborted).toBe(true);
  const count = api.mock.calls.length;
  await vi.advanceTimersByTimeAsync(30_000);
  expect(api.mock.calls).toHaveLength(count);
});

test("na volta à aba, o primeiro fato depois do retorno relê", async () => {
  vi.useFakeTimers();
  const visibility = vi.spyOn(document, "visibilityState", "get").mockReturnValue("visible");
  const update = vi.fn();
  let revision = "one";
  let release: (() => void) | undefined;
  // Como o servidor: o pedido com a revisão atual fica seguro até um fato.
  const api = vi.fn(async (path: string) => {
    if (path.endsWith("after=" + revision)) await new Promise<void>((resolve) => (release = resolve));
    return { revision };
  });
  const pass = (ms: number) => act(async () => void (await vi.advanceTimersByTimeAsync(ms)));
  renderHook(() => useDashboardChanges(api as ApiClient, update));
  await pass(250);
  visibility.mockReturnValue("hidden");
  act(() => void document.dispatchEvent(new Event("visibilitychange")));
  visibility.mockReturnValue("visible");
  act(() => void document.dispatchEvent(new Event("visibilitychange")));
  await pass(250);
  revision = "two";
  await act(async () => checkNotNull(release, "pedido seguro")());
  await pass(1000);
  expect(update).toHaveBeenCalledTimes(1);
  visibility.mockRestore();
});

const crowded = () => new ApiError(409, "Painel aberto em telas demais; feche uma delas");

test("o cursor que só chega depois de uma falha relê: os blocos já podem estar velhos", async () => {
  vi.useFakeTimers();
  const update = vi.fn();
  const api = vi.fn().mockRejectedValueOnce(Error("Offline")).mockResolvedValue({ revision: "one" });
  renderHook(() => useDashboardChanges(api as ApiClient, update));
  await act(async () => {});
  expect(update).not.toHaveBeenCalled();
  await act(async () => {
    await vi.advanceTimersByTimeAsync(4000);
  });
  expect(update).toHaveBeenCalledTimes(1);
});
test("além do limite de telas, a espera tenta de novo a cada 30 s e avisa até voltar", async () => {
  vi.useFakeTimers();
  let limited = true;
  const api = vi.fn(async () => {
    if (limited) throw crowded();
    return { revision: "one" };
  });
  const update = vi.fn();
  const view = renderHook(() => useDashboardChanges(api as ApiClient, update));
  await act(async () => {});
  expect(view.result.current).toBe(true);
  await act(async () => {
    await vi.advanceTimersByTimeAsync(29_999);
  });
  expect(api).toHaveBeenCalledTimes(1);
  limited = false;
  await act(async () => {
    await vi.advanceTimersByTimeAsync(1);
  });
  expect(api).toHaveBeenCalledTimes(2);
  expect(view.result.current).toBe(false);
});

test("o painel além do limite de telas mostra o aviso discreto", async () => {
  const api = vi.fn(async (path: string) => {
    if (path.startsWith("dashboard/changes")) throw crowded();
    return [];
  });
  renderWithPlant(<ShiftDashboard />, { api, actions: ["dashboard.read"] });
  expect(await screen.findByText("atualizando a cada 30 s")).toBeTruthy();
});

const stages = { asOf: "2026-12-30T12:00:00Z", rows: [] };

test("a burst of facts refreshes once", async () => {
  vi.useFakeTimers();
  const visibility = vi.spyOn(document, "visibilityState", "get").mockReturnValue("visible");
  let fact = 0;
  const api = vi.fn(async (path: string) => {
    if (path.startsWith("dashboard/changes")) return { revision: String(fact) };
    return path === "dashboard/current/stages" ? stages : [];
  });
  const reads = () => api.mock.calls.filter(([path]) => path === "dashboard/current/stages").length;
  const pass = (ms: number) => act(async () => void (await vi.advanceTimersByTimeAsync(ms)));
  renderWithPlant(<ShiftDashboard />, { api, actions: ["dashboard.read", "production.read"] });
  await pass(0);
  expect(reads()).toBe(1);
  for (fact = 1; fact < 5; fact++) await pass(200);
  await pass(3000);
  expect(reads()).toBe(2);

  visibility.mockReturnValue("hidden");
  act(() => void document.dispatchEvent(new Event("visibilitychange")));
  fact = 6;
  await pass(60_000);
  expect(reads()).toBe(2);

  visibility.mockReturnValue("visible");
  act(() => void document.dispatchEvent(new Event("visibilitychange")));
  await pass(5000);
  expect(reads()).toBe(3);
  visibility.mockRestore();
});

test("a slow read is not stacked, and the last refresh is read after it", async () => {
  const answers: ((value: unknown) => void)[] = [];
  const api = vi.fn(async (path: string) =>
    path === "dashboard/current/stages" ? new Promise((resolve) => answers.push(resolve)) : new Promise(() => {}),
  );
  renderWithPlant(<ShiftDashboard />, { api, actions: ["production.read"] });
  const update = () => act(async () => void fireEvent.click(screen.getByRole("button", { name: "Atualizar" })));
  await update();
  await update();
  expect(answers).toHaveLength(1);
  await act(async () => checkNotNull(answers[0], "primeira leitura")(stages));
  expect(answers).toHaveLength(2);
  await act(async () => checkNotNull(answers[1], "releitura")(stages));
  expect(answers).toHaveLength(2);
});
