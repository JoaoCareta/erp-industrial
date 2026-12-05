import React from "react";
import { useApi } from "../../shared/session/PlantSession";
import { EntryForm } from "../../shared/ui/EntryForm";
import { correctOpening } from "../api";

type Props = { options: { value: string; label: string }[]; refresh: () => void };

/** Correção do inventário inicial de kits, só do administrador: o motivo vai para a auditoria com o valor anterior. */
export function OpeningCorrection({ options, refresh }: Readonly<Props>) {
  const api = useApi();
  return (
    <details>
      <summary>Corrigir inventário inicial</summary>
      <EntryForm
        command="sales.opening:correction"
        label="Corrigir inventário"
        fields={[
          { name: "productId", label: "Produto da correção", options },
          { name: "quantity", label: "Saldo inicial correto", kind: "integer", min: "0" },
          { name: "reason", label: "Motivo da correção", maxLength: 500 },
        ]}
        submit={(_, v) => correctOpening(api, String(v.productId), { quantity: v.quantity, reason: v.reason })}
        done={refresh}
      />
    </details>
  );
}
