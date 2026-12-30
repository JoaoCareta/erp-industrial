import React, { useCallback, useEffect, useMemo, useRef, useState } from "react";
import type { PreparedSale } from "@erp/costs";
import { plantClient } from "@erp/shared/api/http";
import type { Route } from "@erp/shared/navigation/routes";
import { PlantSessionContext, type PlantSession } from "@erp/shared/session/PlantSession";
import { allowedRoute, menu, menuPage, pageLabel, visibleMenu } from "./menu";
import { toSearch } from "./navigation";
import { PageContent } from "./pages";
import type { useUnsavedEdits } from "./ReloadGuard";
import { StationMenu } from "./StationMenu";

export function StationHeader({
  controls,
  children,
}: Readonly<{ controls: React.ReactNode; children?: React.ReactNode }>) {
  return (
    <header className="station-header">
      <div className="station-bar">
        <div className="station-identity">
          <div className="station-brand">
            <strong>ERP Fábrica</strong>
            <span>Estação de turno</span>
          </div>
          {controls}
        </div>
        {children}
      </div>
    </header>
  );
}

/**
 * Negociação levada de Custos e preços a Vendas. Vale só para a próxima tela: qualquer outra navegação a
 * descarta, então voltar a Vendas pelo menu abre a venda em branco.
 */
function usePreparedSale(navigate: PlantSession["navigate"]) {
  const [draft, setDraft] = useState<PreparedSale>();
  const go = useCallback(
    (route: Route) => {
      setDraft(undefined);
      navigate(route);
    },
    [navigate],
  );
  const prepare = useCallback(
    (next: PreparedSale) => {
      navigate({ page: "sales" });
      setDraft(next);
    },
    [navigate],
  );
  const consume = useCallback(() => setDraft(undefined), []);
  return { navigate: go, sale: { draft, prepare, consume } };
}

/** Título da aba do navegador com a tela aberta; a OS aberta troca pelo número dela. */
function usePageTitle(label: string | undefined, screen: string) {
  useEffect(() => {
    document.title = (label ? label + " · " : "") + "ERP Fábrica";
  }, [label, screen]);
}

/**
 * Ao trocar de tela por um botão que saiu dela (abrir uma OS, voltar à lista), o foco iria para o nada: ele vai ao conteúdo
 * novo, no alto. O clique no menu, que continua na tela, fica com o foco.
 */
function useContentFocus(screen: string) {
  const main = useRef<HTMLElement>(null);
  const shown = useRef(screen);
  useEffect(() => {
    if (shown.current === screen) return;
    shown.current = screen;
    if (document.activeElement !== document.body) return;
    main.current?.focus({ preventScroll: true });
    document.documentElement.scrollTop = 0;
  }, [screen]);
  return main;
}

/**
 * Tela de uma unidade: menu pelas permissões e a rota atual. Cada tela lê a sessão por contexto React.
 * Clicar no item do menu da tela aberta a recarrega (remonta e relê tudo); em outro item, troca de tela. Com algo não
 * salvo, as duas perguntam antes.
 */
export function PlantWorkspace({
  session,
  route,
  redirect,
  denied,
  controls,
  edits,
}: Readonly<{
  session: PlantSession;
  route: Route;
  /** Troca a rota pedida pela aberta, inclusive no endereço, sem entrada nova no histórico. */
  redirect: (from: Route, to: Route) => void;
  /** A tela pedida pelo endereço que a conta não abre: a tela liberada diz isso no alto. */
  denied?: Route;
  controls: React.ReactNode;
  /** O que há de não salvo na tela: a estação pergunta antes de descartar. */
  edits: ReturnType<typeof useUnsavedEdits>;
}>) {
  const { plant, api: rootApi, accountId, previous, navigate: move } = session;
  const { guarded, ask } = edits;
  // Todo botão de tela que leva a outra passa por aqui: com algo não salvo, pergunta antes.
  const asked = useCallback((next: Route) => ask(() => move(next)), [ask, move]);
  const { navigate, sale } = usePreparedSale(asked);
  const api = useMemo(() => guarded(plantClient(rootApi, plant.id)), [guarded, rootApi, plant.id]);
  const value = useMemo(
    () => ({ plant, accountId, api, navigate, previous }),
    [plant, accountId, api, navigate, previous],
  );
  const current = allowedRoute(route, plant);
  // Dia na fábrica A1-16: a tela proibida (pelo endereço ou por uma revogação) dá lugar à primeira liberada também no
  // endereço, para o link compartilhado abrir o que se vê.
  useEffect(() => {
    const opened = allowedRoute(route, plant);
    if (!opened || toSearch(opened) === toSearch(route)) return;
    redirect(route, opened);
  }, [route, plant, redirect]);
  const entries = visibleMenu(plant);
  const page = current && menuPage(current);
  const label = menu.find((entry) => entry.page === page)?.label;
  const [reloads, setReloads] = useState(0);
  /** A aba aberta remonta e relê tudo; outra aba troca de tela. As duas descartam o que não foi salvo. */
  function open(target: Route["page"]) {
    edits.ask(() => {
      navigate({ page: target } as Route);
      if (target === page) setReloads((n) => n + 1);
    }, target !== page);
  }
  const screen = JSON.stringify(current) + "#" + reloads;
  usePageTitle(label, screen);
  const main = useContentFocus(screen);
  return (
    <PlantSessionContext value={value}>
      <a
        className="skip-link"
        href="#conteudo"
        onClick={(event) => {
          event.preventDefault();
          main.current?.focus();
        }}
      >
        Pular para o conteúdo
      </a>
      <StationHeader controls={controls}>
        {(entries.length > 1 || plant.financeUrl) && (
          <StationMenu entries={entries} page={page} label={label} financeUrl={plant.financeUrl} open={open} />
        )}
      </StationHeader>
      <main ref={main} id="conteudo" tabIndex={-1} className="workspace-content" key={screen} {...edits.watch}>
        {denied && (
          <p className="station-notice">
            <output>Você não tem acesso a {pageLabel(denied)}. Peça ao administrador.</output>
          </p>
        )}
        {page !== "orders" && page !== "kanban" && <h1>{label ?? "Nenhum módulo liberado"}</h1>}
        {current && <PageContent route={current} sale={sale} />}
      </main>
    </PlantSessionContext>
  );
}
