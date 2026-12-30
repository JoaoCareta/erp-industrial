import { useCallback, useEffect, useRef, useState } from "react";
import type { EngineeringSheet, Page, Route } from "@erp/shared/navigation/routes";

/**
 * Rotas na query string (`?page=order&orderId=...`). O caminho continua `/`, então recarregar a tela
 * não depende de reescrita no servidor, e o fragmento fica livre para o retorno do login OIDC (que volta à raiz, `loginReturn`).
 */
type Read = (key: string) => string | undefined;

function planning(text: Read): Route {
  const version = Number(text("version"));
  const productId = text("productId");
  return productId && Number.isSafeInteger(version) && version > 0
    ? { page: "planning", productId, version }
    : { page: "planning" };
}

const sheets: readonly EngineeringSheet[] = ["product", "bundle", "intermediateProduct", "part"];

function engineering(text: Read): Route {
  const sheet = sheets.find((known) => known === text("sheet"));
  return sheet ? { page: "engineering", sheet, itemId: text("itemId") } : { page: "engineering" };
}

function newOrder(text: Read): Route {
  const quantity = Number(text("quantity"));
  const productId = text("productId");
  return productId && Number.isSafeInteger(quantity) && quantity > 0
    ? { page: "newOrder", productId, quantity }
    : { page: "newOrder" };
}

function order(text: Read): Route {
  const orderId = text("orderId");
  return orderId ? { page: "order", orderId } : { page: "orders" };
}

/** Cada página lê só os seus parâmetros; os demais são ignorados. */
const parsers: Record<Page, (text: Read) => Route> = {
  team: () => ({ page: "team" }),
  access: (text) => (text("tab") === "teams" ? { page: "access", tab: "teams" } : { page: "access" }),
  dashboard: () => ({ page: "dashboard" }),
  productivity: () => ({ page: "productivity" }),
  costs: () => ({ page: "costs" }),
  planning,
  outsourcing: (text) => ({ page: "outsourcing", lotId: text("lotId") }),
  purchases: (text) => ({ page: "purchases", purchaseId: text("purchaseId") }),
  sales: (text) => ({ page: "sales", saleId: text("saleId"), dispatchId: text("dispatchId") }),
  engineering,
  stock: (text) => ({ page: "stock", materialId: text("materialId") }),
  kanban: (text) => ({ page: "kanban", orderId: text("orderId"), stage: text("stage") }),
  orders: () => ({ page: "orders" }),
  newOrder,
  order,
};

export function toSearch(route: Route): string {
  const params = new URLSearchParams();
  // Toda rota tem só textos e números (Route): nenhum valor vira "[object Object]".
  const entries = Object.entries(route) as [string, string | number | undefined][];
  for (const [key, value] of entries) if (value !== undefined) params.set(key, String(value));
  return "?" + params.toString();
}

/** Lê a rota da URL. Sem página, ou com uma desconhecida, abre o Painel do turno (ou a primeira tela liberada). */
export function fromSearch(search: string): Route {
  const params = new URLSearchParams(search);
  const page = params.get("page") ?? "";
  const parse = Object.hasOwn(parsers, page) ? parsers[page as Page] : parsers.dashboard;
  return parse((key) => params.get(key) || undefined);
}

/** A tela aberta, a anterior e, quando o endereço pediu uma tela proibida, a que foi negada. */
type Visit = { route: Route; previous?: Route; denied?: Route };

/** A posição da entrada atual no histórico desta aba, guardada nela mesma. */
const position = () => (window.history.state as { at?: number } | null)?.at ?? 0;

/** O endereço sem a âncora: entradas com o mesmo são a mesma tela. */
const screenOf = (href: string) => href.split("#")[0];

/** Estado da rota sincronizado com o histórico do navegador, inclusive o botão Voltar. */
export function useRoute(edits?: { pending: () => boolean; ask: (leave: () => void) => void }) {
  const { pending, ask } = edits ?? {};
  const [{ route, previous, denied }, setVisit] = useState<Visit>(() => ({
    route: fromSearch(window.location.search),
  }));
  const setRoute = useCallback((next: Route) => setVisit((now) => ({ route: next, previous: now.route })), []);
  /** A posição da tela mostrada: com ela, o Voltar e o Avançar desfeitos voltam exatamente à entrada dela. */
  const shown = useRef(position());
  /** O endereço da entrada mostrada. */
  const seen = useRef(window.location.href);
  useEffect(() => {
    window.history.replaceState({ at: shown.current }, "");
    const restore = () => {
      const { href } = window.location;
      // Sem posição gravada, é uma âncora da própria tela. O mesmo link outra vez troca a entrada em vez de criar outra.
      if (!window.history.state) {
        if (href !== seen.current) shown.current++;
        seen.current = href;
        window.history.replaceState({ at: shown.current }, "");
        return;
      }
      const at = position();
      const back = shown.current - at;
      const stays = back === 0 || screenOf(href) === screenOf(seen.current);
      if (!pending?.() || stays) {
        shown.current = at;
        seen.current = href;
        // Com algo digitado, o que fica na mesma tela (a âncora, ou o retorno pedido logo abaixo) não relê a rota.
        return pending?.() ? undefined : setRoute(fromSearch(window.location.search));
      }
      // O navegador já trocou de entrada: volta à da tela mostrada, e a saída confirmada repete o passo.
      window.history.go(back);
      ask?.(() => window.history.go(-back));
    };
    window.addEventListener("popstate", restore);
    return () => window.removeEventListener("popstate", restore);
  }, [pending, ask, setRoute]);
  const navigate = useCallback(
    (next: Route) => {
      const search = toSearch(next);
      if (search !== window.location.search) {
        window.history.pushState({ at: ++shown.current }, "", search);
        seen.current = window.location.href;
      }
      setRoute(next);
    },
    [setRoute],
  );
  /**
   * A tela que a estação abriu no lugar da pedida ([from], proibida): o endereço passa a ser o dela, sem entrada nova no
   * histórico. Se o endereço já pede outra tela (um clique no menu chegou antes do efeito que redireciona), nada muda.
   */
  const replace = useCallback((from: Route, next: Route) => {
    if (toSearch(fromSearch(window.location.search)) !== toSearch(from)) return;
    // Só a tela pedida pelo endereço merece o aviso; a entrada sem página abre a primeira liberada, sem dizer nada.
    const asked = new URLSearchParams(window.location.search).has("page");
    window.history.replaceState({ at: shown.current }, "", toSearch(next));
    seen.current = window.location.href;
    setVisit({ route: next, denied: asked ? from : undefined });
  }, []);
  return { route, previous, denied, navigate, replace };
}
