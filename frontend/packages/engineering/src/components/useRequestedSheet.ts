import { useEffect, useRef } from "react";
import { goTo } from "@erp/shared/ui/goTo";
import type { Item } from "../domain/catalog";

type State = { view: unknown; sheet: unknown; choose: (id: string) => void };

/**
 * A ficha pedida pelo endereço ([requested]): abre assim que o cadastro chega e leva a pessoa ao título dela, uma vez só. O
 * item que não existe ou não está ativo não abre nada: a aba fica na busca. O `ref` devolvido é o da seção da ficha.
 */
export function useRequestedSheet(requested: string, items: Item[], { view, sheet, choose }: State) {
  const section = useRef<HTMLElement>(null);
  const pending = useRef(requested);
  const opening = useRef(false);
  useEffect(() => {
    if (!pending.current || !items.length) return;
    const item = items.find((i) => i.id === pending.current && i.value.active);
    pending.current = "";
    if (!item) return;
    opening.current = true;
    choose(item.id);
  }, [items, choose]);
  useEffect(() => {
    if (!opening.current || !(view || sheet)) return;
    opening.current = false;
    goTo(section.current?.querySelector("h3") ?? null);
  }, [view, sheet]);
  return section;
}
