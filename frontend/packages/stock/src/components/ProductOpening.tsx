import React from "react";
import { textLimits } from "@erp/shared/domain/textLimits";
import { kits, KITS_MAX } from "@erp/shared/format/quantity";
import { useAllowed, useApi, usePermission } from "@erp/shared/session/PlantSession";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import type { Raw } from "@erp/shared/ui/entryValues";
import { correctOpening, registerOpening, type StockProduct } from "../api";

/** O mínimo que as vendas já comprometem: a correção não fica abaixo dele. O servidor recusa o mesmo. */
const committed = (p: StockProduct) => p.opening - (p.physical - p.reserved - p.disputed);

const coversSales = (least: number) => (values: Raw) =>
  Number(values.quantity) < least
    ? {
        name: "quantity",
        text: "As vendas já comprometem " + kits(least) + ": o saldo inicial correto é de no mínimo " + least + ".",
      }
    : null;

/**
 * O inventário inicial do produto acabado, lançado uma vez, mesmo com 0; o que já foi registrado só o administrador corrige,
 * e o motivo vai para a auditoria com o valor anterior.
 */
export function ProductOpening({ product, changed }: Readonly<{ product: StockProduct; changed: () => void }>) {
  const api = useApi();
  const canOpen = useAllowed("sales.stock.unit", "stock.write");
  const canCorrect = usePermission("admin.open");
  const max = String(KITS_MAX);
  return (
    <>
      {canOpen && (
        <EntryArea open={!product.opened}>
          <EntryForm
            command={"stock.product.opening:" + product.id}
            label="Registrar inventário inicial"
            fields={[{ name: "quantity", label: "Saldo inicial (unidades)", kind: "integer", min: "0", max }]}
            confirmation="Inventário inicial registrado."
            submit={(id, v) => registerOpening(api, product.id, id, v.quantity)}
            done={changed}
          />
        </EntryArea>
      )}
      {canCorrect && product.opened && (
        <details className="action-disclosure">
          <summary>Corrigir inventário inicial</summary>
          <EntryForm
            command={"stock.product.opening:correction:" + product.id}
            label="Corrigir inventário"
            fields={[
              { name: "quantity", label: "Saldo inicial correto (unidades)", kind: "integer", min: "0", max },
              { name: "reason", label: "Motivo da correção", maxLength: textLimits.note },
            ]}
            check={coversSales(committed(product))}
            confirmation="Inventário inicial corrigido."
            submit={(_, v) =>
              correctOpening(api, product.id, { quantity: Number(v.quantity), reason: String(v.reason) })
            }
            done={changed}
          />
        </details>
      )}
    </>
  );
}
