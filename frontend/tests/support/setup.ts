import { cleanup, configure } from "@testing-library/react";
import { afterEach, vi } from "vitest";

/**
 * Nenhuma tela testada espera relógio: um findBy só aguarda trabalho de CPU (respostas simuladas, que resolvem na hora, e
 * renderização), às vezes em cadeia, como a OS que só depois de aberta pede o custeio. Com a máquina carregada esse
 * trabalho fica dez vezes mais lento e passa de 1 s, o padrão; 5 s cobre isso com folga e cabe no limite do teste.
 */
configure({ asyncUtilTimeout: 5000 });

declare global {
  var IS_REACT_ACT_ENVIRONMENT: boolean;
}
/** O React só confere o `act` com isto ligado; a Testing Library liga e desliga em volta das próprias esperas. */
globalThis.IS_REACT_ACT_ENVIRONMENT = true;

/** O jsdom ainda não abre `<dialog>` como janela modal. */
HTMLDialogElement.prototype.showModal ??= function (this: HTMLDialogElement) {
  this.open = true;
};
HTMLDialogElement.prototype.close ??= function (this: HTMLDialogElement) {
  this.open = false;
  this.dispatchEvent(new Event("close"));
};

/** O jsdom não desenha a página nem rola até um elemento. */
Element.prototype.scrollIntoView ??= function () {};

/** Cada teste começa na raiz, sem estado de navegador nem globais substituídos. */
afterEach(() => {
  cleanup();
  sessionStorage.clear();
  localStorage.clear();
  window.history.replaceState(null, "", "/");
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
  vi.useRealTimers();
});
