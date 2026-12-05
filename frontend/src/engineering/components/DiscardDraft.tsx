import React, { useState } from "react";
import { ConfirmDialog } from "../../shared/ui/ConfirmDialog";

/** Exclui o rascunho em aberto da ficha, depois de confirmar. A versão publicada não muda. */
export function DiscardDraft({ discard }: Readonly<{ discard: () => void }>) {
  const [confirming, setConfirming] = useState(false);
  return (
    <>
      <button type="button" onClick={() => setConfirming(true)}>
        Excluir rascunho
      </button>
      {confirming && (
        <ConfirmDialog
          title="Excluir rascunho?"
          confirm="Excluir"
          cancel="Manter rascunho"
          onConfirm={discard}
          close={() => setConfirming(false)}
        >
          O rascunho salvo desta ficha será excluído de vez. As versões publicadas não mudam.
        </ConfirmDialog>
      )}
    </>
  );
}
