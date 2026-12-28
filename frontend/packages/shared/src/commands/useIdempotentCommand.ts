import { useCallback, useRef, useState } from "react";
import { ApiError, Status } from "../api/http";

/** Valida o que foi lido do armazenamento. Dados de outra versão ou adulterados viram `null`. */
export type IntentParser<I> = (raw: unknown) => I | null;

export type Outcome<R> =
  | { status: "confirmed"; result: R }
  | { status: "refused"; error: ApiError }
  | { status: "unconfirmed"; error: unknown }
  | { status: "busy" };

/**
 * O que fica na aba (a intenção do comando e a tela pedida antes do login) é gravado codificado (`encodeURIComponent`):
 * nenhum caractere vindo da tela ou do servidor chega cru ao armazenamento. Quem lê já aceita só o formato esperado; a
 * codificação fecha o caminho para quem lê o `sessionStorage` sem passar por aí. Uma intenção antiga, gravada sem
 * codificar, ainda é lida. Devolve falso quando o navegador não tem espaço; o reenvio, já guardado, não grava de novo.
 */
export function store(key: string, stored: string): boolean {
  if (storedText(key) === stored) return true;
  try {
    sessionStorage.setItem(key, encodeURIComponent(stored));
    return true;
  } catch {
    return false;
  }
}

export function storedText(key: string): string | null {
  const raw = sessionStorage.getItem(key);
  if (raw === null) return null;
  try {
    return decodeURIComponent(raw);
  } catch {
    return raw;
  }
}

function read<I>(key: string, parse: IntentParser<I>): I | null {
  try {
    return parse(JSON.parse(storedText(key) ?? "null"));
  } catch {
    return null;
  }
}

/** Remove a intenção somente se ainda for a mesma: uma resposta atrasada não apaga um comando mais novo. */
function release(key: string, intent: string) {
  if (storedText(key) === intent) sessionStorage.removeItem(key);
}

/** Prefixos das chaves de comando no `sessionStorage`: o de cada tela (`useCommandKey`) e o dos formulários (`EntryForm`). */
export const COMMAND_PREFIX = "erp.command.";
export const ENTRY_PREFIX = "erp.entry.";
const NO_SPACE = "Nada foi enviado: o navegador está sem espaço. Feche a aba e abra o sistema de novo.";

/** Ao sair, nenhum rascunho fica no computador para a próxima pessoa (plano da auditoria, P2.4). */
export function forgetAllCommands() {
  const keys = Array.from({ length: sessionStorage.length }, (_, i) => sessionStorage.key(i));
  const command = (key: string) => key.startsWith(COMMAND_PREFIX) || key.startsWith(ENTRY_PREFIX);
  for (const key of keys) if (key !== null && command(key)) sessionStorage.removeItem(key);
}

/** Há um comando guardado nesta aba para a chave? */
export function hasPendingCommand(key: string): boolean {
  return sessionStorage.getItem(key) !== null;
}

/**
 * A única implementação de comando idempotente: a chave e a carga ficam no `sessionStorage` antes do
 * envio e sobrevivem a recarga até o servidor confirmar ou recusar. Uma resposta perdida mantém a
 * intenção para reenvio com a mesma chave; uma recusa definitiva (4xx de domínio, inclusive 403) a descarta.
 * Dois acionamentos antes da resposta enviam um só pedido.
 */
export function useIdempotentCommand<I>(key: string, parse: IntentParser<I>) {
  const [pending, setPending] = useState<I | null>(() => read(key, parse));
  const [busy, setBusy] = useState(false);
  const lock = useRef(false);

  const forget = useCallback(
    (stored: string) => {
      release(key, stored);
      setPending((current) => (current !== null && JSON.stringify(current) === stored ? null : current));
    },
    [key],
  );

  const submit = useCallback(
    async <R>(intent: I, send: (intent: I) => Promise<R>): Promise<Outcome<R>> => {
      if (lock.current) return { status: "busy" };
      // Grava só a intenção remontada pelo próprio leitor, campo a campo: nada fora do formato chega ao armazenamento.
      const accepted = parse(structuredClone(intent));
      if (accepted === null) return { status: "refused", error: new ApiError(Status.BAD_REQUEST, "Dados inválidos.") };
      const stored = JSON.stringify(accepted);
      // Sem a chave guardada, uma resposta perdida não teria como ser consultada: nada é enviado.
      if (!store(key, stored)) return { status: "refused", error: new ApiError(Status.BAD_REQUEST, NO_SPACE) };
      lock.current = true;
      setBusy(true);
      setPending(accepted);
      try {
        const result = await send(intent);
        forget(stored);
        return { status: "confirmed", result };
      } catch (error) {
        if (error instanceof ApiError && error.refused) {
          forget(stored);
          return { status: "refused", error };
        }
        return { status: "unconfirmed", error };
      } finally {
        lock.current = false;
        setBusy(false);
      }
    },
    [key, parse, forget],
  );

  /** Descarta a intenção, por exemplo quando o extrato do servidor já mostra o lançamento. */
  const discard = useCallback((intent: I) => forget(JSON.stringify(intent)), [forget]);

  return { pending, busy, submit, discard };
}
