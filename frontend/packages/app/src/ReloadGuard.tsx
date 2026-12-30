import React, { useCallback, useEffect, useMemo, useRef, useState } from "react";
import type { ApiClient } from "@erp/shared/api/http";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";

/** Cancelar o evento faz o navegador perguntar antes de recarregar, fechar a aba ou sair do sistema. */
const warn = (event: BeforeUnloadEvent) => event.preventDefault();

/**
 * O ouvinte de `beforeunload` só existe enquanto [pending] diz que há algo não salvo; `check` reavalia. Sem nada a perder
 * ([clean]: a unidade saiu da tela, por exemplo), não sobra pergunta aberta para voltar depois.
 */
function useLeaveWarning(pending: () => boolean, clean: () => void) {
  const warning = useMemo(() => {
    // Cancelar e Fechar cadastros tiram o formulário da tela sem evento nenhum: a mudança na árvore é o aviso.
    const observer = new MutationObserver(() => check());
    const stop = () => {
      observer.disconnect();
      window.removeEventListener("beforeunload", warn);
    };
    function check() {
      if (!pending()) {
        clean();
        return stop();
      }
      window.addEventListener("beforeunload", warn);
      observer.observe(document.body, { childList: true, subtree: true });
    }
    return { check, stop };
  }, [pending, clean]);
  useEffect(() => warning.stop, [warning]);
  return warning.check;
}

/** Faz o que descarta o digitado: na hora ou, com algo não salvo, depois da confirmação. */
export type Ask = (proceed: () => void, leaving?: boolean) => void;

/**
 * Formulários da tela com algo digitado depois da última gravação. Um formulário que saiu da tela (Cancelar, Fechar
 * cadastros) não conta. Ele conta como salvo quando a gravação dele parte ([guarded]), e volta a contar se o servidor recusa
 * ou não responde; o envio que a própria tela recusa não grava nada (achado 2 do manual). O que só calcula e nunca grava
 * (`data-calculates`: custo, separação e reposição) não conta.
 *
 * Com um deles aberto, o que passa por `ask` e o Voltar do navegador abrem a [UnsavedDialog] (`dialog`), e recarregar ou
 * fechar a aba traz o aviso do próprio navegador.
 */
export function useUnsavedEdits() {
  const edited = useRef(new Set<HTMLFormElement>());
  const sent = useRef<HTMLFormElement | null>(null);
  const [question, setQuestion] = useState<{ leaving: boolean; proceed: () => void } | null>(null);
  const pending = useCallback(() => [...edited.current].some((form) => form.isConnected), []);
  const close = useCallback(() => setQuestion(null), []);
  const check = useLeaveWarning(pending, close);
  const ask: Ask = useCallback(
    (proceed, leaving = true) => {
      const discard = () => {
        edited.current.clear();
        check();
        proceed();
      };
      if (pending()) setQuestion({ leaving, proceed: discard });
      else discard();
    },
    [pending, check],
  );
  const watch = {
    // `change` só nasce em campo de formulário, e `submit` no próprio formulário.
    onChange: (event: React.ChangeEvent) => {
      sent.current = null;
      const form = (event.target as Element).closest("form");
      if (form && !form.matches("[data-calculates]")) edited.current.add(form);
      check();
    },
    // Na captura, antes do `submit` da tela: Permissões grava dentro dele.
    onSubmitCapture: (event: React.SubmitEvent) => {
      const form = event.target as HTMLFormElement;
      sent.current = edited.current.has(form) ? form : null;
    },
  };
  /** O cliente [api] da tela, que devolve o formulário enviado aos não salvos quando a gravação dele falha. */
  const guarded = useCallback(
    (api: ApiClient): ApiClient => {
      return async (path, method, body, signal) => {
        if (!method || method === "GET") return api(path, method, body, signal);
        const form = sent.current;
        sent.current = null;
        if (form) edited.current.delete(form);
        check();
        try {
          return await api(path, method, body, signal);
        } catch (error) {
          if (form) edited.current.add(form);
          check();
          throw error;
        }
      };
    },
    [check],
  );
  const dialog = question && <UnsavedDialog {...question} close={close} />;
  return { watch, guarded, pending, ask, dialog };
}

/** Pergunta antes de recarregar a tela ou, com [leaving], de sair dela. */
function UnsavedDialog({
  leaving,
  proceed,
  close,
}: Readonly<{ leaving: boolean; proceed: () => void; close: () => void }>) {
  return (
    <ConfirmDialog
      title={leaving ? "Sair desta tela?" : "Recarregar a tela?"}
      confirm={leaving ? "Sair e descartar" : "Recarregar e descartar"}
      cancel="Continuar editando"
      onConfirm={proceed}
      close={close}
    >
      Há informações não salvas nesta tela. {leaving ? "Ao sair" : "Ao recarregar"}, elas serão perdidas.
    </ConfirmDialog>
  );
}
