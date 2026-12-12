import React from "react";
import { useApi } from "@erp/shared/session/PlantSession";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { correctOpening } from "../api";
import { coversSales } from "../domain/refusals";

type Props = {
  options: { value: string; label: string }[];
  /** O mínimo do inventário inicial de cada produto que as vendas já comprometem. */
  committed: Map<string, number>;
  refresh: () => void;
};

/** Correção do inventário inicial de kits, só do administrador: o motivo vai para a auditoria com o valor anterior. */
export function OpeningCorrection({ options, committed, refresh }: Readonly<Props>) {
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
        check={coversSales(committed)}
        submit={(_, v) => correctOpening(api, String(v.productId), { quantity: v.quantity, reason: v.reason })}
        done={refresh}
      />
    </details>
  );
}
