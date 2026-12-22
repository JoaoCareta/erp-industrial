import { counted } from "@erp/shared/domain/plural";
import { kits } from "@erp/shared/format/quantity";
import React, { useState } from "react";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { ReadError } from "@erp/shared/ui/ReadError";
import { ConfirmedEntry } from "./ConfirmedEntry";
import { cancelSale, salesPaths, ship, type Dispatch, type Sale } from "../api";
import { atMost, firstOf, notBefore } from "../domain/refusals";
import { DispatchOperations } from "./DispatchOperations";
import { count, useDateField } from "./fields";
import { shipmentLabel } from "../domain/shipping";
import { useSalesAccess } from "./useSalesAccess";

/**
 * Expedição, cancelamento antes da saída, estorno comercial e inspeção física por expedição. A última expedição, o
 * cancelamento, o último estorno e a última inspeção tiram o formulário da tela, e a confirmação fica no lugar.
 */
export function SaleOperations({
  sale,
  refresh,
  dispatchId,
}: Readonly<{
  sale: Sale;
  refresh: () => void;
  dispatchId?: string;
}>) {
  const api = useApi();
  const { canSell } = useSalesAccess();
  const timeZone = useTimeZone();
  const date = useDateField();
  const shipments = useRead<Dispatch[]>(api, salesPaths.dispatches(sale.id));
  const [active, setActive] = useState(dispatchId ?? "");
  if (shipments.value === "error")
    return <ReadError message="Não foi possível carregar as expedições da venda." retry={shipments.reload} />;
  if (!shipments.value) return <p>Consultando expedições…</p>;
  const dispatch = shipments.value.find((d) => d.id === active) ?? shipments.value[0];
  const done = () => {
    shipments.refresh();
    refresh();
  };
  return (
    <>
      {canSell && (
        <EntryArea open={sale.status === "confirmed"}>
          <EntryForm
            command={"sales.ship:" + sale.id}
            label="Registrar expedição"
            fields={[
              date("Data da expedição", sale.date),
              count("quantity", "Unidades a expedir", "1", sale.quantity - sale.shipped),
            ]}
            check={firstOf(
              notBefore("date", "da expedição", sale.date, "da venda"),
              atMost(
                "quantity",
                sale.quantity - sale.shipped,
                (n) =>
                  "A expedição cabe até " +
                  kits(n) +
                  ": " +
                  counted(sale.quantity, "vendida", "vendidas") +
                  ", " +
                  counted(sale.shipped, "já expedida", "já expedidas") +
                  ".",
              ),
            )}
            submit={(id, v) => ship(api, sale.id, id, v)}
            done={done}
          />
          {sale.shipped === 0 && (
            <details className="action-disclosure">
              <summary>Cancelar venda antes da expedição</summary>
              <ConfirmedEntry
                danger
                title="Cancelar venda?"
                effect={"A reserva de " + kits(sale.quantity) + " volta ao disponível. A venda cancelada não reabre."}
                confirm="Cancelar venda"
                cancel="Manter venda"
              >
                <EntryForm
                  command={"sales.cancel:" + sale.id}
                  label="Confirmar cancelamento"
                  fields={[date("Data do cancelamento", sale.date)]}
                  check={notBefore("date", "do cancelamento", sale.date, "da venda")}
                  submit={(_, v) => cancelSale(api, sale.id, v)}
                  done={done}
                />
              </ConfirmedEntry>
            </details>
          )}
        </EntryArea>
      )}
      {dispatch && (
        <>
          <label>
            Expedição{" "}
            <select value={dispatch.id} onChange={(e) => setActive(e.target.value)}>
              {shipments.value.map((d) => (
                <option value={d.id} key={d.id}>
                  {shipmentLabel(d, timeZone)}
                </option>
              ))}
            </select>
          </label>
          <DispatchOperations sale={sale} dispatch={dispatch} done={done} />
        </>
      )}
    </>
  );
}
