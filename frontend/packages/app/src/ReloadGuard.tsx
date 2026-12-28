import React, { useCallback, useRef } from "react";
import type { ApiClient } from "@erp/shared/api/http";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";

/**
 * Formulários da tela com algo digitado depois da última gravação. Um formulário que saiu da tela (Cancelar, Fechar
 * cadastros) não conta. Ele conta como salvo quando a gravação dele parte ([guarded]), e volta a contar se o servidor recusa
 * ou não responde; o envio que a própria tela recusa não grava nada (achado 2 do manual). O que só calcula e nunca grava
 * (`data-calculates`: custo, separação e reposição) não conta.
 */
export function useUnsavedEdits() {
  const edited = useRef(new Set<HTMLFormElement>());
  const sent = useRef<HTMLFormElement | null>(null);
  const watch = {
    // `change` só nasce em campo de formulário, e `submit` no próprio formulário.
    onChange: (event: React.ChangeEvent) => {
      sent.current = null;
      const form = (event.target as Element).closest("form");
      if (form && !form.matches("[data-calculates]")) edited.current.add(form);
    },
    // Na captura, antes do `submit` da tela: Permissões grava dentro dele.
    onSubmitCapture: (event: React.SubmitEvent) => {
      const form = event.target as HTMLFormElement;
      sent.current = edited.current.has(form) ? form : null;
    },
  };
  /** O cliente [api] da tela, que devolve o formulário enviado aos não salvos quando a gravação dele falha. */
  const guarded = useCallback((api: ApiClient): ApiClient => {
    return async (path, method, body, signal) => {
      if (!method || method === "GET") return api(path, method, body, signal);
      const form = sent.current;
      sent.current = null;
      if (form) edited.current.delete(form);
      try {
        return await api(path, method, body, signal);
      } catch (error) {
        if (form) edited.current.add(form);
        throw error;
      }
    };
  }, []);
  const pending = () => [...edited.current].some((form) => form.isConnected);
  const forget = () => edited.current.clear();
  return { watch, guarded, pending, forget };
}

/** Pergunta antes de recarregar a tela ou, com [leaving], de trocar de aba quando há informações não salvas. */
export function UnsavedDialog({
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
