import React, { createContext, useCallback, useContext, useId, useMemo, useState, type ReactNode } from "react";
import { StatusLine } from "./StatusLine";

const Reported = createContext<(message: string) => void>(() => undefined);

/** Cada formulário também entrega a sua mensagem à área em volta dele, quando há uma ([EntryArea]). */
export const useAreaReport = () => useContext(Reported);

type Scope = { claim: (id: string) => void; shown: (id: string) => boolean };
const Latest = createContext<Scope | null>(null);

/**
 * Tela com várias ações, como o histórico de compras com um estorno por linha: só a mensagem da última ação fica (V09).
 * Sem [LastAction] em volta, cada formulário mostra a sua, como antes.
 */
export function LastAction({ children }: Readonly<{ children: ReactNode }>) {
  const [latest, setLatest] = useState("");
  const scope = useMemo(() => ({ claim: setLatest, shown: (id: string) => latest === "" || latest === id }), [latest]);
  return <Latest.Provider value={scope}>{children}</Latest.Provider>;
}

/**
 * A ação de um formulário (ou de uma [EntryArea]): [take] a torna a última; [claim] faz o mesmo com uma mensagem nova (a
 * apagada não conta). [visible] devolve a mensagem enquanto a ação for a última, senão texto vazio.
 */
export function useLastAction() {
  const id = useId();
  const scope = useContext(Latest);
  const shown = scope?.shown(id) ?? true;
  const take = useCallback(() => scope?.claim(id), [scope, id]);
  const claim = (message: string) => {
    if (message) take();
  };
  return { take, claim, shown, visible: (message: string) => (shown ? message : "") };
}

/**
 * Formulários que saem da tela quando a última ação não deixa nada a fazer: a venda toda expedida ou cancelada, o
 * intermediário conferido até o fim, a estimativa registrada. Enquanto `open` valer, a área desenha os formulários;
 * depois, a mensagem da última ação fica no lugar deles, como nas demais ações. Ao reabrir, a área começa sem mensagem.
 */
export function EntryArea({ open, children }: Readonly<{ open: boolean; children: ReactNode }>) {
  const [last, setLast] = useState({ open, message: "" });
  // Os formulários da área são uma ação só para [LastAction]: a área fechada mostra a mensagem enquanto ela for a última.
  const action = useLastAction();
  const { take, shown } = action;
  const scope = useMemo(() => ({ claim: take, shown: () => shown }), [take, shown]);
  const report = useCallback((message: string) => setLast({ open, message }), [open]);
  if (last.open !== open) setLast({ open, message: open ? "" : last.message });
  if (open)
    return (
      <Latest.Provider value={scope}>
        <Reported.Provider value={report}>{children}</Reported.Provider>
      </Latest.Provider>
    );
  return last.message && action.shown ? <StatusLine>{last.message}</StatusLine> : null;
}
