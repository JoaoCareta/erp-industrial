import { useLayoutEffect, useRef } from "react";
import { itemAt } from "../domain/itemAt";
import { glow, moves, slide } from "./motion";

type Seen = Map<string, { top: number; voided: boolean }>;

/** Mais linhas novas do que isso é outra página, outro filtro ou outra busca, e não um registro que entrou. */
const ARRIVALS_MAX = 3;

/** As linhas que entraram numa tabela que continua a mesma: poucas, com alguma que ficou, e sem sair mais do que entrou. */
export function arrivals(before: ReadonlySet<string>, after: readonly string[]): string[] {
  const added = after.filter((id) => !before.has(id));
  const kept = after.length - added.length;
  return kept > 0 && added.length <= ARRIVALS_MAX && before.size - kept <= added.length ? added : [];
}

/** A linha nova acende e as outras deslizam para abrir espaço; a que acabou de ser estornada acende em vermelho. */
export function useRowMotion(rows: readonly { id: string; voided?: boolean }[]) {
  const body = useRef<HTMLTableSectionElement>(null);
  const seen = useRef<Seen | null>(null);
  useLayoutEffect(() => {
    const lines = body.current?.rows;
    if (!lines) return;
    const now: Seen = new Map(
      rows.map(({ id, voided = false }, i) => [id, { top: itemAt(lines, i).offsetTop, voided }] as const),
    );
    const before = seen.current;
    seen.current = now;
    if (!before) return;
    const added = arrivals(new Set(before.keys()), [...now.keys()]);
    rows.forEach(({ id, voided }, i) => {
      const last = before.get(id);
      if (added.includes(id)) glow(itemAt(lines, i), "rgb(255 196 0 / 28%)");
      else if (voided && last && !last.voided) glow(itemAt(lines, i), "rgb(255 183 175 / 28%)");
      const offset = added.length && last ? last.top - itemAt(lines, i).offsetTop : 0;
      if (offset && moves()) slide(itemAt(lines, i), offset);
    });
  }, [rows]);
  return body;
}
