import { useCallback, useEffect, useState } from "react";
import type { ApiClient } from "../api/http";

type Value<T> = T | "error" | null;

/**
 * Leitura que pertence à tela montada: respostas atrasadas, de outro caminho ou de uma tela já
 * desmontada são descartadas. `null` enquanto carrega, `"error"` quando falha.
 */
export function useRead<T>(api: ApiClient, path: string | null, refreshKey = 0) {
  const [result, setResult] = useState<{ path: string | null; value: Value<T> } | null>(null);
  const value = result?.path === path && result ? result.value : null;
  const [generation, setGeneration] = useState(0);
  const setValue = useCallback((next: Value<T>) => setResult({ path, value: next }), [path]);
  useEffect(() => {
    if (path === null) return;
    const controller = new AbortController();
    const { signal } = controller;
    api<T>(path, "GET", undefined, signal).then(
      (next) => {
        if (!signal.aborted) setResult({ path, value: next });
      },
      () => {
        if (!signal.aborted) setResult({ path, value: "error" });
      },
    );
    return () => controller.abort();
  }, [api, path, generation, refreshKey]);
  /** Volta ao estado de consulta (`null`) e lê de novo: para o botão Tentar novamente. */
  const reload = useCallback(() => {
    setResult({ path, value: null });
    setGeneration((n) => n + 1);
  }, [path]);
  /**
   * Lê de novo mantendo o valor atual na tela até a resposta chegar. Use depois de um comando:
   * a seção não volta a `Consultando…`, então não perde o foco nem a mensagem do resultado.
   */
  const refresh = useCallback(() => setGeneration((n) => n + 1), []);
  return { value, setValue, reload, refresh };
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
