import React, { useRef } from "react";
import { ConfirmDialog } from "../shared/ui/ConfirmDialog";

/**
 * Formulários da tela com algo digitado depois do último envio. Um formulário que saiu da tela (Cancelar, Fechar
 * cadastros) não conta. Enviar conta como salvo: se o servidor recusar, a mensagem de erro já está na tela.
 */
export function useUnsavedEdits() {
  const edited = useRef(new Set<HTMLFormElement>());
  const watch = {
    // `change` só nasce em campo de formulário, e `submit` no próprio formulário.
    onChange: (event: React.FormEvent) => {
      const form = (event.target as Element).closest("form");
      if (form) edited.current.add(form);
    },
    onSubmit: (event: React.FormEvent) => edited.current.delete(event.target as HTMLFormElement),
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
