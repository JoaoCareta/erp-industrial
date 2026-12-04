import { cleanup } from "@testing-library/react";
import { afterEach, vi } from "vitest";

/** O jsdom ainda não abre `<dialog>` como janela modal. */
HTMLDialogElement.prototype.showModal ??= function (this: HTMLDialogElement) {
  this.open = true;
};
HTMLDialogElement.prototype.close ??= function (this: HTMLDialogElement) {
  this.open = false;
  this.dispatchEvent(new Event("close"));
};

/** Cada teste começa na raiz, sem estado de navegador nem globais substituídos. */
afterEach(() => {
  cleanup();
  sessionStorage.clear();
  localStorage.clear();
  window.history.replaceState(null, "", "/");
  vi.unstubAllGlobals();
  vi.useRealTimers();
});
