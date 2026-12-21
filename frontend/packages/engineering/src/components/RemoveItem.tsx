import React, { useState } from "react";
import { createPortal } from "react-dom";
import { usePermission } from "@erp/shared/session/PlantSession";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";
import type { FormKind, Item } from "../domain/catalog";

/** Os cadastros que têm ficha: excluir um deles leva as versões e os rascunhos dela (ADR 0020). */
const withSheet = new Set<FormKind>(["product", "bundle", "subproduct", "part"]);

/**
 * Excluir o cadastro em edição. Só o administrador vê o botão; os demais tiram o cadastro de uso desmarcando Ativo.
 * A exclusão é definitiva e pede confirmação; o servidor recusa o que já está em ficha, estoque ou outro registro.
 */
export function RemoveItem({
  item,
  kind,
  disabled,
  remove,
}: Readonly<{ item: Item; kind: FormKind; disabled: boolean; remove: (item: Item) => void }>) {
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
            onConfirm={() => remove(item)}
            close={() => setConfirming(false)}
          >
            {item.value.code} · {item.value.name} será excluído de vez
            {withSheet.has(kind) && ", com as versões e os rascunhos da ficha dele"}. Para só tirá-lo de uso, desmarque
            Ativo.
          </ConfirmDialog>,
          document.body,
        )}
    </>
  );
}
