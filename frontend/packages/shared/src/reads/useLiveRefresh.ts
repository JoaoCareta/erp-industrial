import { useCallback, useEffect, useState } from "react";

/** Voltar à aba dispara `visibilitychange` e `focus` em seguida: cada releitura absorve um parceiro nesta janela. */
const RETURN_PAIR_MS = 500;

/**
 * Uma política de atualização para as telas de turno: relê ao voltar o foco, quando a aba volta a
 * ficar visível e, se `intervalMs` for informado, periodicamente enquanto a aba está visível.
 * Devolve uma revisão para usar como `refreshKey` e a ação manual de atualizar.
 */
export function useLiveRefresh(intervalMs?: number) {
  const [revision, setRevision] = useState(0);
  const refresh = useCallback(() => setRevision((n) => n + 1), []);
  useEffect(() => {
    const visible = () => {
      if (document.visibilityState === "visible") refresh();
    };
    let last = { type: "", at: 0 };
    const returned = ({ type }: Event) => {
      if (document.visibilityState !== "visible") return;
      const at = Date.now();
      if (type !== last.type && at - last.at < RETURN_PAIR_MS) {
        last = { type: "", at: 0 };
        return;
      }
      last = { type, at };
      visible();
    };
    const timer = intervalMs ? window.setInterval(visible, intervalMs) : undefined;
    window.addEventListener("focus", returned);
    document.addEventListener("visibilitychange", returned);
    return () => {
      window.clearInterval(timer);
      window.removeEventListener("focus", returned);
      document.removeEventListener("visibilitychange", returned);
    };
  }, [intervalMs, refresh]);
  return { revision, refresh };
}
