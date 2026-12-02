import { act, cleanup, renderHook } from "@testing-library/react";
import { afterEach, expect, test, vi } from "vitest";
import { useDashboardChanges } from "../src/dashboard/hooks/useDashboardChanges";
import type { ApiClient } from "../src/shared/api/http";

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.restoreAllMocks();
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
  await act(async () => {});
  expect(update).toHaveBeenCalledTimes(1);
  await act(async () => {
    await vi.advanceTimersByTimeAsync(250);
  });
  expect(update).toHaveBeenCalledTimes(1);
  fail = true;
  await act(async () => {
    await vi.advanceTimersByTimeAsync(250);
  });
  fail = false;
  revision = "two";
  await act(async () => {
    await vi.advanceTimersByTimeAsync(3000);
  });
  expect(update).toHaveBeenCalledTimes(2);
  await act(async () => {
    await vi.advanceTimersByTimeAsync(250);
  });
  const last = api.mock.calls.at(-1)!;
  expect(last[0]).toBe("dashboard/changes?after=two");
  vi.spyOn(document, "visibilityState", "get").mockReturnValue("hidden");
  act(() => document.dispatchEvent(new Event("visibilitychange")));
  expect(last[3]?.aborted).toBe(true);
  await act(async () => {
    complete!({ revision: "late" });
  });
  expect(update).toHaveBeenCalledTimes(2);
  vi.spyOn(document, "visibilityState", "get").mockReturnValue("visible");
  act(() => document.dispatchEvent(new Event("visibilitychange")));
  const active = api.mock.calls.at(-1)![3]!;
  view.unmount();
  expect(active.aborted).toBe(true);
  const count = api.mock.calls.length;
  await vi.advanceTimersByTimeAsync(30_000);
  expect(api.mock.calls).toHaveLength(count);
});
