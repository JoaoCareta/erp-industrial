import { store, storedText } from "@erp/shared/commands/useIdempotentCommand";
import { fromSearch, toSearch } from "./navigation";

/**
 * O login volta sempre à raiz (ADR 0033): a tela pedida pelo endereço fica guardada na aba enquanto a pessoa entra. A tela
 * retomada é remontada pelas rotas da própria aplicação, então nenhum texto guardado leva a outro endereço.
 */
const LOGIN_ROUTE = "erp.login-route";
const asksPage = (search: string) => new URLSearchParams(search).has("page");

/**
 * Guarda a tela do endereço antes de ir ao login. A volta do login, na raiz, não pede tela nenhuma e não apaga a guardada.
 * Com o armazenamento cheio, o login não para: a pessoa entra pela primeira tela liberada.
 */
export function rememberRoute() {
  const { search } = window.location;
  if (asksPage(search)) store(LOGIN_ROUTE, search);
}

/** Depois de entrar, devolve ao endereço a tela guardada, uma vez só. */
export function resumeRoute() {
  const stored = storedText(LOGIN_ROUTE);
  sessionStorage.removeItem(LOGIN_ROUTE);
  if (stored && asksPage(stored)) window.history.replaceState(null, "", toSearch(fromSearch(stored)));
}
