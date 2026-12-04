import React, { useRef } from "react";
import { ConfirmDialog } from "../shared/ui/ConfirmDialog";

/**
 * Formulários da tela com algo digitado depois do último envio. Um formulário que saiu da tela (Cancelar, Fechar
 * cadastros) não conta. Enviar conta como salvo: se o servidor recusar, a mensagem de erro já está na tela.
 */
export function useUnsavedEdits() {
  const edited = useRef(new Set<HTMLFormElement>());
  const formOf = (event: React.SyntheticEvent) =>
    event.target instanceof Element ? event.target.closest("form") : null;
  const watch = {
    onChange: (event: React.FormEvent) => {
      const form = formOf(event);
      if (form) edited.current.add(form);
    },
    onSubmit: (event: React.FormEvent) => {
      const form = formOf(event);
      if (form) edited.current.delete(form);
    },
  };
  const pending = () => [...edited.current].some((form) => form.isConnected);
  const forget = () => edited.current.clear();
  return { watch, pending, forget };
}

/** Pergunta antes de recarregar uma tela com informações não salvas. */
export function ReloadDialog({ reload, close }: Readonly<{ reload: () => void; close: () => void }>) {
  return (
    <ConfirmDialog
      title="Recarregar a tela?"
      confirm="Recarregar e descartar"
      cancel="Continuar editando"
      onConfirm={reload}
      close={close}
    >
      Há informações não salvas nesta tela. Ao recarregar, elas serão perdidas.
    </ConfirmDialog>
  );
}
