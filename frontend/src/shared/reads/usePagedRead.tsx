import React, { useEffect, useState } from "react";
import type { ApiClient } from "../api/http";
import { useRead } from "./useRead";

/** Página de uma lista do servidor: até 100 itens; `next` pede a seguinte e é nulo na última. */
export type Page<T> = { items: T[]; next: string | null };

const withCursor = (path: string, cursor: string | undefined) =>
  cursor === undefined ? path : path + (path.includes("?") ? "&" : "?") + "after=" + encodeURIComponent(cursor);

/** Lê uma lista paginada por cursor. A pilha de cursores permite voltar às páginas mais recentes. */
export function usePagedRead<T>(api: ApiClient, path: string | null, refreshKey = 0) {
  const [state, setState] = useState<{ path: string | null; cursors: string[] }>({ path, cursors: [] });
  // Outra lista (filtro novo) começa da primeira página.
  const cursors = state.path === path ? state.cursors : [];
  const read = useRead<Page<T>>(api, path === null ? null : withCursor(path, cursors.at(-1)), refreshKey);
  // Filtro ou página nova mantém a última página na tela até a resposta: o campo digitado não some.
  const [shown, show] = useState<Page<T> | null>(null);
  useEffect(() => {
    if (read.value !== null && read.value !== "error") show(read.value);
  }, [read.value]);
  const value = read.value ?? (path === null ? null : shown);
  const page = value === "error" ? null : value;
  const nav = (
    <div className="page-nav">
      {cursors.length > 0 && (
        <button type="button" onClick={() => setState({ path, cursors: cursors.slice(0, -1) })}>
          Mais recentes
        </button>
      )}
      {page?.next != null && (
        <button type="button" onClick={() => setState({ path, cursors: [...cursors, page.next as string] })}>
          Mais antigos
        </button>
      )}
    </div>
  );
  return { ...read, items: value === "error" || value === null ? value : value.items, nav };
}

/** O valor só muda depois de [ms] sem novas mudanças: a busca digitada não consulta a cada tecla. */
export function useDebounced<T>(value: T, ms = 300): T {
  const [settled, settle] = useState(value);
  useEffect(() => {
    const timer = window.setTimeout(() => settle(value), ms);
    return () => window.clearTimeout(timer);
  }, [value, ms]);
  return settled;
}
