import { useCallback, useState } from "react";

export type Run = (action: () => Promise<void>) => Promise<void>;

export const LOADING = "Carregando…";

/**
 * Executa uma ação da engenharia mostrando "Carregando…" e, na falha, a mensagem recebida.
 * `notify` mostra um aviso no mesmo lugar, como a confirmação de um produto cadastrado.
 */
export function useRun(): { notice: string; run: Run; notify: (message: string) => void } {
  const [notice, setNotice] = useState("");
  const run = useCallback<Run>(async (action) => {
    setNotice(LOADING);
    try {
      await action();
      setNotice("");
    } catch (error) {
      setNotice((error as Error).message);
    }
  }, []);
  return { notice, run, notify: setNotice };
}
