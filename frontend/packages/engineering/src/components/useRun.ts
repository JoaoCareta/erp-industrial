import { useCallback, useState } from "react";
import { isConflict } from "@erp/shared/api/http";

export type Run = (action: () => Promise<void>) => Promise<void>;

export const LOADING = "Carregando…";

/** O resultado do último envio de uma ficha, ao lado dos botões dela: a confirmação ou a recusa (dia na fábrica, R2-01). */
export type Outcome = { text: string; refusal?: boolean };
export const NO_OUTCOME: Outcome = { text: "" };

/** O envio de uma ficha ([action]): a recusa vai para [show], ao lado dos botões, e não para o topo da página (R2-01). */
export const refusedNear = (show: (outcome: Outcome) => void, action: () => Promise<void>) => async () => {
  show(NO_OUTCOME);
  try {
    await action();
  } catch (error) {
    show({ text: (error as Error).message, refusal: true });
  }
};

/**
 * Grava um cadastro ([send]) e relê a lista, também no conflito: abrir o item de novo parte da versão atual. A edição aberta
 * continua com o que foi digitado e com a revisão dela (ADR 0043).
 */
export async function savedAndReread<T>(send: () => Promise<T>, reread: () => unknown): Promise<T> {
  try {
    const saved = await send();
    await reread();
    return saved;
  } catch (error) {
    if (isConflict(error)) await reread();
    throw error;
  }
}

/** A confirmação de salvar o rascunho de uma ficha, ao lado dos botões dela. */
export const DRAFT_SAVED = "Rascunho salvo.";
/** A confirmação de publicar a ficha, acima da versão publicada. */
export const sheetPublished = (version: number) => "Ficha publicada: V" + version + ".";
/** A confirmação de excluir uma versão da ficha, no mesmo lugar. */
export const versionRemoved = (version: number) => "V" + version + " excluída.";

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
