import React from "react";
import { formatDateTime } from "@erp/shared/format/dates";
import { kits } from "@erp/shared/format/quantity";
import { useTimeZone } from "@erp/shared/session/PlantSession";
import { DataTable } from "@erp/shared/ui/DataTable";
import { adjustmentRange, movementTitles, type ProductBalance } from "../domain/movements";

/** Os ajustes do estoque do produto (ADR 0055), do mais novo ao mais antigo; [nav] troca a página. */
export function ProductLedger({
  adjustments,
  nav,
}: Readonly<{ adjustments: ProductBalance["adjustments"]["items"]; nav: React.ReactNode }>) {
  const timeZone = useTimeZone();
  if (!adjustments.length) return null;
  return (
    <section className="stock-history product-history">
      <h2>Extrato de movimentos</h2>
      <DataTable
        label="Extrato de movimentos"
        columns={["Data e hora", { label: "Movimento", text: true }, "Quantidade"]}
        rows={adjustments.map((a) => ({
          id: a.requestId,
          cells: [
            <time key="when" dateTime={a.occurredAt}>
              {formatDateTime(a.occurredAt, timeZone)}
            </time>,
            <span key="what">
              {movementTitles.adjustment}
              {a.actorName && <> · {a.actorName}</>} <small>{adjustmentRange(a)}</small>
            </span>,
            kits(a.target - a.previous),
          ],
        }))}
      />
      {nav}
    </section>
  );
}
