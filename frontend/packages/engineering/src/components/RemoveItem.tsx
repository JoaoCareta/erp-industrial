import React from "react";
import { usePermission } from "@erp/shared/session/PlantSession";
import type { FormKind, Item } from "../domain/catalog";
import { RemoveButton } from "./RemoveButton";

/** Os cadastros que têm ficha: excluir um deles leva as versões e os rascunhos dela (ADR 0020). */
const withSheet = new Set<FormKind>(["product", "bundle", "intermediateProduct", "part"]);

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
  if (!canRemove) return null;
  return (
    <RemoveButton
      label="Excluir cadastro"
      className="catalog-remove"
      disabled={disabled}
      title="Excluir cadastro?"
      confirm="Excluir"
      cancel="Manter cadastro"
      remove={() => remove(item)}
    >
      {item.value.code} · {item.value.name} será excluído de vez
      {withSheet.has(kind) && ", com as versões e os rascunhos da ficha dele"}. Para só tirá-lo de uso, desmarque Ativo.
    </RemoveButton>
  );
}
