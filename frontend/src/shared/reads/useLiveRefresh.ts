import { useCallback, useEffect, useState } from "react";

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
    const timer = intervalMs ? window.setInterval(visible, intervalMs) : undefined;
    window.addEventListener("focus", visible);
    document.addEventListener("visibilitychange", visible);
    return () => {
      window.clearInterval(timer);
      window.removeEventListener("focus", visible);
      document.removeEventListener("visibilitychange", visible);
    };
  }, [intervalMs, refresh]);
  return { revision, refresh };
}
