import React, { useRef } from "react";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";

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
