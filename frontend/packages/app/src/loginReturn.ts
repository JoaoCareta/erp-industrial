import { fromSearch, toSearch } from "./navigation";

/**
 * O login volta sempre à raiz (ADR 0033): a tela pedida pelo endereço fica guardada na aba enquanto a pessoa entra. A tela
 * retomada é remontada pelas rotas da própria aplicação, então nenhum texto guardado leva a outro endereço.
 */
const LOGIN_ROUTE = "erp.login-route";
const asksPage = (search: string) => new URLSearchParams(search).has("page");

/** Guarda a tela do endereço antes de ir ao login. A volta do login, na raiz, não pede tela nenhuma e não apaga a guardada. */
export function rememberRoute() {
  const { search } = window.location;
  if (!asksPage(search)) return;
  try {
    sessionStorage.setItem(LOGIN_ROUTE, search);
  } catch {
    // Com o armazenamento cheio, o login não para: a pessoa entra pela primeira tela liberada.
  }
}

/** Depois de entrar, devolve ao endereço a tela guardada, uma vez só. */
export function resumeRoute() {
  const stored = sessionStorage.getItem(LOGIN_ROUTE);
  sessionStorage.removeItem(LOGIN_ROUTE);
  if (stored && asksPage(stored)) window.history.replaceState(null, "", toSearch(fromSearch(stored)));
}
