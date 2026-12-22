import { useCallback, useRef } from "react";
import { goTo } from "@erp/shared/ui/goTo";

/** `ref` do título do item aberto: leva a pessoa até ele uma vez, e não de novo a cada página do extrato. */
export function useOpenedHeading() {
  const seen = useRef(false);
  return useCallback((heading: HTMLElement | null) => {
    if (!heading || seen.current) return;
    seen.current = true;
    goTo(heading);
  }, []);
}
