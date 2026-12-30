import React from "react";
import { KITS_MAX } from "@erp/shared/format/quantity";
import { useApi, usePermission } from "@erp/shared/session/PlantSession";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { registerOpening, type StockProduct } from "../api";

/**
 * O inventário inicial do produto acabado, só do administrador (ADR 0054): lançado uma vez, mesmo com 0. Depois dele, ou do primeiro
 * ajuste do estoque, o saldo se corrige no ajuste (ADR 0055).
 */
export function ProductOpening({ product, changed }: Readonly<{ product: StockProduct; changed: () => void }>) {
  const api = useApi();
  const administrator = usePermission("admin.open");
  if (!administrator) return null;
  return (
    <EntryArea open={!product.opened}>
      <EntryForm
        command={"stock.product.opening:" + product.id}
        label="Registrar inventário inicial"
        fields={[
          {
            name: "quantity",
            label: "Saldo inicial (unidades)",
            kind: "integer",
            min: "0",
            max: String(KITS_MAX),
          },
        ]}
        confirmation="Inventário inicial registrado."
        submit={(id, v) => registerOpening(api, product.id, id, v.quantity)}
        done={changed}
      />
    </EntryArea>
  );
}
