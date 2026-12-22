import React from "react";
import { usePermission } from "@erp/shared/session/PlantSession";
import { RemoveButton } from "./RemoveButton";

type Props = {
  /** O nome do cadastro da ficha. */
  name: string;
  version: number;
  /** O que acontece com quem já usa a versão. */
  children: React.ReactNode;
  remove: () => void;
};

/** Exclui a versão em consulta, depois de confirmar. Só o administrador que edita fichas vê o botão (ADR 0020). */
export function RemoveVersion({ name, version, children, remove }: Readonly<Props>) {
  const canEdit = usePermission("engineering.edit");
  const canRemove = usePermission("admin.open");
  if (!canEdit || !canRemove) return null;
  return (
    <RemoveButton
      label={"Excluir V" + version}
      title={"Excluir a V" + version + " de " + name + "?"}
      confirm="Excluir versão"
      cancel="Manter versão"
      remove={remove}
    >
      {children}
    </RemoveButton>
  );
}
