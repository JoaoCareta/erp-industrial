import { useState } from "react";

/**
 * O último valor que a leitura entregou: fica enquanto ela recarrega ou falha, para a tela não desmontar o que depende
 * dele. `null` antes da primeira resposta boa; o que mostrar no lugar do dado velho é decisão de quem usa.
 */
export function useLatest<T>(value: T | "error" | null): T | null {
  const [last, setLast] = useState<T | null>(null);
  const fresh = value === "error" ? null : value;
  if (fresh !== null && fresh !== last) setLast(fresh);
  return fresh ?? last;
}
