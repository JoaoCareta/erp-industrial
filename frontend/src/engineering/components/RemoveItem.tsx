import React, { useState } from "react";
import { createPortal } from "react-dom";
import { usePermission } from "../../shared/session/PlantSession";
import { ConfirmDialog } from "../../shared/ui/ConfirmDialog";
import type { Item } from "../domain/catalog";

/**
 * Excluir o cadastro em edição. Só o administrador vê o botão; os demais tiram o cadastro de uso desmarcando Ativo.
 * A exclusão é definitiva e pede confirmação; o servidor recusa o que já está em ficha, estoque ou outro registro.
 */
export function RemoveItem({
  item,
  disabled,
  remove,
}: Readonly<{ item: Item; disabled: boolean; remove: () => void }>) {
  const canRemove = usePermission("admin.open");
  const [confirming, setConfirming] = useState(false);
  if (!canRemove) return null;
  return (
    <>
      <button type="button" disabled={disabled} onClick={() => setConfirming(true)}>
        Excluir cadastro
      </button>
      {/* Fora do formulário do cadastro: formulário dentro de formulário não vale em HTML. */}
      {confirming &&
        createPortal(
          <ConfirmDialog
            title="Excluir cadastro?"
            confirm="Excluir"
            cancel="Manter cadastro"
            onConfirm={remove}
            close={() => setConfirming(false)}
          >
            {item.value.code} · {item.value.name} será excluído de vez. Para só tirá-lo de uso, desmarque Ativo.
          </ConfirmDialog>,
          document.body,
        )}
    </>
  );
}
