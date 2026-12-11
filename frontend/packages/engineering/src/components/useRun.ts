import { useCallback, useState } from "react";

export type Run = (action: () => Promise<void>) => Promise<void>;

export const LOADING = "Carregando…";

/** A confirmação de salvar o rascunho de uma ficha, ao lado dos botões dela. */
export const DRAFT_SAVED = "Rascunho salvo.";
/** A confirmação de publicar a ficha, acima da versão publicada. */
export const sheetPublished = (version: number) => "Ficha publicada: V" + version + ".";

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
