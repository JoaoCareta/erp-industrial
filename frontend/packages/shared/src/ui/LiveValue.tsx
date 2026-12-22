import React, { createContext, useContext, useEffect, useState } from "react";

/** Os valores já vistos por uma tela que se desmonta e volta (o quadro do Kanban), pelo `id` de cada um. */
export const LiveMemory = createContext<Map<string, string> | null>(null);

/**
 * Valor que muda com a tela aberta: rola do antigo para o novo e acende por um instante. O leitor de tela só vê o novo; o
 * antigo fica no `data-before`, que o motion.css desenha. [id]: o nome dele na memória da tela ([LiveMemory]).
 */
export function LiveValue({ children: value, id }: Readonly<{ children: string; id?: string }>) {
  const memory = useContext(LiveMemory);
  const [shown, setShown] = useState<{ value: string; before?: string }>(() => ({
    value: (id !== undefined && memory?.get(id)) || value,
  }));
  if (shown.value !== value) setShown({ value, before: shown.value });
  useEffect(() => {
    if (id !== undefined) memory?.set(id, value);
  }, [memory, id, value]);
  return (
    <span key={value} className="live-value" data-before={shown.before}>
      {value}
    </span>
  );
}
