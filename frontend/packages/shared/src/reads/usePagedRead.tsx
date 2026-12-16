import React, { useEffect, useState } from "react";
import type { ApiClient } from "../api/http";
import { useRead } from "./useRead";

/** Página de uma lista do servidor: até 100 itens; `next` pede a seguinte e é nulo na última. */
export type Page<T> = { items: T[]; next: string | null };

export function withCursor(path: string, cursor: string | undefined) {
  if (cursor === undefined) return path;
  const separator = path.includes("?") ? "&" : "?";
  return path + separator + "after=" + encodeURIComponent(cursor);
}

/** Rótulos dos botões de página: voltar (`back`) e avançar (`forward`). */
export type PageLabels = { back: string; forward: string };
/**
 * Os rótulos e [turned], que roda ao trocar de página: a lista comprida leva a pessoa de volta ao começo, porque o botão
 * clicado some com a página.
 */
export type PageOptions = PageLabels & { turned?: () => void };

/** Lista da mais nova para a mais antiga (o padrão). */
export const byDate: PageLabels = { back: "Mais recentes", forward: "Mais antigos" };
/** Lista em ordem de nome. */
export const byName: PageLabels = { back: "Anteriores", forward: "Próximos" };

/** Navegação entre páginas: a pilha de cursores volta às páginas anteriores. */
export function PageNav({
  cursors,
  next,
  go,
  labels = byDate,
}: Readonly<{
  cursors: string[];
  next: string | null;
  go: (cursors: string[]) => void;
  labels?: PageLabels;
}>) {
  return (
    <div className="page-nav">
      {cursors.length > 0 && (
        <button type="button" onClick={() => go(cursors.slice(0, -1))}>
          {labels.back}
        </button>
      )}
      {next !== null && (
        <button type="button" onClick={() => go([...cursors, next])}>
          {labels.forward}
        </button>
      )}
    </div>
  );
}

const refusedPage: Page<never> = { items: [], next: null };

/** Filtro recusado pelo servidor: a lista fica vazia com o motivo, e o resto da tela continua de pé. */
function shownPage<T>(read: { value: Page<T> | "error" | null; refusal: string | null }, shown: Page<T> | null) {
  if (read.refusal !== null) return refusedPage;
  return read.value ?? shown;
}

const isPage = <T,>(value: Page<T> | "error" | null): value is Page<T> => value !== null && value !== "error";

const isWhole = (page: Page<unknown> | null, cursors: string[]) => cursors.length === 0 && !page?.next;

/**
 * Lê uma lista paginada por cursor. A pilha de cursores permite voltar às páginas mais recentes. [whole] diz que a página
 * é a lista toda: vazia e com outras páginas, ela não quer dizer que não há nada.
 */
export function usePagedRead<T>(api: ApiClient, path: string | null, refreshKey = 0, options?: PageOptions) {
  const [state, setState] = useState<{ path: string | null; cursors: string[] }>({ path, cursors: [] });
  // Outra lista (filtro novo) começa da primeira página.
  const cursors = state.path === path ? state.cursors : [];
  const read = useRead<Page<T>>(api, path === null ? null : withCursor(path, cursors.at(-1)), refreshKey);
  // Filtro ou página nova mantém a última página na tela até a resposta: o campo digitado não some.
  const [shown, setShown] = useState<Page<T> | null>(null);
  if (isPage(read.value) && read.value !== shown) setShown(read.value);
  const value = shownPage(read, path === null ? null : shown);
  const page = isPage(value) ? value : null;
  const go = (next: string[]) => {
    setState({ path, cursors: next });
    options?.turned?.();
  };
  const nav = (
    <>
      {read.refusal !== null && <p role="alert">{read.refusal}</p>}
      <PageNav cursors={cursors} next={page?.next ?? null} go={go} labels={options} />
    </>
  );
  return { ...read, items: page ? page.items : (value as null | "error"), whole: isWhole(page, cursors), nav };
}

/** O valor só muda depois de [ms] sem novas mudanças: a busca digitada não consulta a cada tecla. */
export function useDebounced<T>(value: T, ms = 300): T {
  const [settled, setSettled] = useState(value);
  useEffect(() => {
    const timer = window.setTimeout(() => setSettled(value), ms);
    return () => window.clearTimeout(timer);
  }, [value, ms]);
  return settled;
}
