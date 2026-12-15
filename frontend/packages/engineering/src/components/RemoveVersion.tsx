import React, { useState } from "react";
import { usePermission } from "@erp/shared/session/PlantSession";
import { ConfirmDialog } from "@erp/shared/ui/ConfirmDialog";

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
  const canRemove = usePermission("admin.open");
  const [confirming, setConfirming] = useState(false);
  if (!canRemove) return null;
  return (
    <>
      <button type="button" onClick={() => setConfirming(true)}>
        Excluir V{version}
      </button>
      {confirming && (
        <ConfirmDialog
          title={"Excluir a V" + version + " de " + name + "?"}
          confirm="Excluir versão"
          cancel="Manter versão"
          onConfirm={remove}
          close={() => setConfirming(false)}
        >
          {children}
        </ConfirmDialog>
      )}
    </>
  );
}
