import { useCallback, useEffect, useState } from "react";
import { ApiError, Status, type ApiClient } from "../api/http";

type Value<T> = T | "error" | null;
type Result<T> = { path: string | null; value: Value<T>; refusal: string | null };

/**
 * Motivo de uma leitura que o servidor recusou com a mensagem do domínio (filtro fora da regra, id inexistente): a
 * tela o mostra junto do campo e fica de pé. Falha passageira, 403 ou recusa sem mensagem não têm motivo.
 */
export function readRefusal(error: unknown): string | null {
  if (!(error instanceof ApiError) || !error.refused || error.status === Status.FORBIDDEN) return null;
  return error.serverMessage ?? null;
}

/**
 * Leitura que pertence à tela montada: respostas atrasadas, de outro caminho ou de uma tela já
 * desmontada são descartadas. `null` enquanto carrega, `"error"` quando falha; `refusal` traz o motivo de uma recusa.
 * Um `refreshKey` novo aborta a leitura em andamento e lê de novo. Com `waits`, das telas que releem sozinhas, ele espera
 * a resposta e lê uma vez depois dela: o servidor lento não acumula pedidos, e o último aviso não se perde.
 */
export function useRead<T>(api: ApiClient, path: string | null, refreshKey = 0, waits = false) {
  const [result, setResult] = useState<Result<T> | null>(null);
  const current = result?.path === path ? result : null;
  const value = current ? current.value : null;
  const [generation, setGeneration] = useState(0);
  const [held, setHeld] = useState({ path, key: refreshKey });
  const [settled, setSettled] = useState("");
  const request = `${generation}:${waits ? held.key : refreshKey}:${path}`;
  // O caminho novo já leva a chave atual: sem isso, a chave que esperava pedia uma segunda leitura dele.
  if (held.path !== path || (held.key !== refreshKey && settled === request)) setHeld({ path, key: refreshKey });
  const setValue = useCallback((next: Value<T>) => setResult({ path, value: next, refusal: null }), [path]);
  useEffect(() => {
    if (path === null) return;
    const controller = new AbortController();
    const { signal } = controller;
    api<T>(path, "GET", undefined, signal).then(
      (next) => {
        if (signal.aborted) return;
        setSettled(request);
        setResult({ path, value: next, refusal: null });
      },
      (error: unknown) => {
        if (signal.aborted) return;
        setSettled(request);
        setResult({ path, value: "error", refusal: readRefusal(error) });
      },
    );
    return () => controller.abort();
  }, [api, path, request]);
  /** Volta ao estado de consulta (`null`) e lê de novo: para o botão Tentar novamente. */
  const reload = useCallback(() => {
    setResult({ path, value: null, refusal: null });
    setGeneration((n) => n + 1);
  }, [path]);
  /**
   * Lê de novo mantendo o valor atual na tela até a resposta chegar. Use depois de um comando:
   * a seção não volta a `Consultando…`, então não perde o foco nem a mensagem do resultado.
   */
  const refresh = useCallback(() => setGeneration((n) => n + 1), []);
  return { value, setValue, reload, refresh, refusal: current?.refusal ?? null };
}

/** Valor carregado ou `null` enquanto carrega ou após falha. */
export function loaded<T>(value: Value<T>): T | null {
  return value === "error" ? null : value;
}

/** Agenda a próxima baixa que sai da janela pelo intervalo entre os dois instantes do servidor. */
export function useSnapshotExpiry(snapshot: { asOf: string; expiresAt?: string | null } | null, reload: () => void) {
  useEffect(() => {
    if (!snapshot?.expiresAt) return;
    const delay = Date.parse(snapshot.expiresAt) - Date.parse(snapshot.asOf);
    const timer = window.setTimeout(reload, Math.max(1, delay + 1));
    return () => window.clearTimeout(timer);
  }, [snapshot, reload]);
}
