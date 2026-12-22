import React from "react";
import { RemoveButton } from "./RemoveButton";

/** Exclui o rascunho em aberto da ficha, depois de confirmar. A versão publicada não muda. */
export const DiscardDraft = ({ discard }: Readonly<{ discard: () => void }>) => (
  <RemoveButton
    label="Excluir rascunho"
    title="Excluir rascunho?"
    confirm="Excluir"
    cancel="Manter rascunho"
    remove={discard}
  >
    O rascunho salvo desta ficha será excluído de vez. As versões publicadas não mudam.
  </RemoveButton>
);
