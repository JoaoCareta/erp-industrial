import React from "react";
import { useApi } from "@erp/shared/session/PlantSession";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { movePart, type PartMoveBody } from "../api";
import { currentPlace, describeMove, manualMoves } from "../domain/partMovements";

/** Lançamento manual de uma peça; a chave do comando é por peça, para um envio pendente não ir para outra. */
export function PartMovementForm({ partId, free, done }: Readonly<{ partId: string; free: number; done: () => void }>) {
  const api = useApi();
  const part = { free };
  return (
    <EntryForm
      command={"stock.parts:" + partId}
      label="Lançar movimento"
      fields={[
        { name: "kind", label: "Operação", options: manualMoves },
        { name: "quantity", label: "Quantidade de peças", kind: "integer", min: "1" },
        { name: "reason", label: "Motivo", maxLength: 500 },
      ]}
      shown={{ after: "kind", label: "Peças estão em", value: (v) => currentPlace(v.kind, part) }}
      preview={(v) => describeMove(v.kind, part, Number(v.quantity))}
      // O formulário já converteu `kind` e `reason` em texto e `quantity` em número.
      submit={(key, v) => movePart(api, partId, key, v as PartMoveBody)}
      done={done}
    />
  );
}
