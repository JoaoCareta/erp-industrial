import { useState } from "react";

export type Run = (action: () => Promise<void>) => Promise<void>;

export const LOADING = "Carregando…";

/** Executa uma ação da engenharia mostrando "Carregando…" e, na falha, a mensagem recebida. */
export function useRun(): { notice: string; run: Run } {
  const [notice, setNotice] = useState("");
  const run: Run = async (action) => {
    setNotice(LOADING);
    try {
      await action();
      setNotice("");
    } catch (error) {
      setNotice((error as Error).message);
    }
  };
  return { notice, run };
}
