import { cleanup } from "@testing-library/react";
import { afterEach, vi } from "vitest";

/** Cada teste começa na raiz, sem estado de navegador nem globais substituídos. */
afterEach(() => {
  cleanup();
  sessionStorage.clear();
  localStorage.clear();
  window.history.replaceState(null, "", "/");
  vi.unstubAllGlobals();
  vi.useRealTimers();
});
