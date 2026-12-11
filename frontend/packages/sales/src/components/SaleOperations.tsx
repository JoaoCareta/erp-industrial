import { counted } from "@erp/shared/domain/plural";
import { kits } from "@erp/shared/format/quantity";
import React, { useState } from "react";
import { useRead } from "@erp/shared/reads/useRead";
import { useApi, useTimeZone } from "@erp/shared/session/PlantSession";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import { EntryForm, type EntryField } from "@erp/shared/ui/EntryForm";
import { ReadError } from "@erp/shared/ui/ReadError";
import { adjust, cancelSale, inspect, salesPaths, ship, type Dispatch, type Sale } from "../api";
import { atMost, firstOf, notBefore, someReturned } from "../domain/refusals";
import { shipmentLabel } from "../domain/shipping";
import { useSalesAccess } from "./useSalesAccess";

const count = (name: string, label: string, min = "0", max?: number): EntryField => ({
  name,
  label,
  kind: "integer",
  min,
  max: max?.toString(),
});
/** A data do evento, a partir da data de origem dele ([min]): a da venda ou a da expedição. */
const date = (label: string, min: string): EntryField => ({ name: "date", label, kind: "date", min });
const reason = (label: string): EntryField => ({ name: "reason", label, maxLength: 500 });

function DispatchOperations({ sale, dispatch, done }: Readonly<{ sale: Sale; dispatch: Dispatch; done: () => void }>) {
  const api = useApi();
  const { canSell, canOpen: canInspect } = useSalesAccess();
  return (
    <>
      <p>
        {counted(dispatch.quantity, "expedido", "expedidos")} · {counted(dispatch.adjusted, "estornado", "estornados")}{" "}
        · {counted(dispatch.inspected, "inspecionado", "inspecionados")}
      </p>
      {canSell && (
        <EntryArea key={"adjust:" + dispatch.id} open={dispatch.adjusted < dispatch.quantity}>
          <details>
            <summary>Estorno comercial</summary>
            <EntryForm
              command={"sales.adjust:" + sale.id + ":" + dispatch.id}
              label="Reconhecer estorno"
              fields={[
                date("Data do estorno", dispatch.date),
                count("quantity", "Kits estornados", "1", dispatch.quantity - dispatch.adjusted),
                reason("Motivo do estorno"),
              ]}
              check={firstOf(
                notBefore("date", "do estorno", dispatch.date, "da expedição"),
                atMost(
                  "quantity",
                  dispatch.quantity - dispatch.adjusted,
                  (n) =>
                    "O estorno cabe até " +
                    kits(n) +
                    ": " +
                    dispatch.quantity +
                    " expedidos, " +
                    dispatch.adjusted +
                    " já estornados.",
                ),
              )}
              submit={(id, v) => adjust(api, { saleId: sale.id, dispatchId: dispatch.id }, id, v)}
              done={done}
            />
          </details>
        </EntryArea>
      )}
      {canInspect && (
        <EntryArea key={"inspect:" + dispatch.id} open={dispatch.inspected < dispatch.quantity}>
          <details>
            <summary>Inspeção física da devolução</summary>
            <EntryForm
              command={"sales.inspect:" + sale.id + ":" + dispatch.id}
              label="Registrar inspeção"
              fields={[
                date("Data da inspeção", dispatch.date),
                count("good", "Aproveitáveis"),
                count("damaged", "Avariados"),
                reason("Motivo da inspeção"),
              ]}
              check={firstOf(notBefore("date", "da inspeção", dispatch.date, "da expedição"), someReturned)}
              submit={(id, v) => inspect(api, { saleId: sale.id, dispatchId: dispatch.id }, id, v)}
              done={done}
            />
          </details>
        </EntryArea>
      )}
    </>
  );
}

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
  const shipments = useRead<Dispatch[]>(api, salesPaths.dispatches(sale.id));
  const [active, setActive] = useState(dispatchId ?? "");
  if (shipments.value === "error") return <ReadError retry={shipments.reload} />;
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
              count("quantity", "Kits a expedir", "1", sale.quantity - sale.shipped),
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
                  sale.quantity +
                  " vendidos, " +
                  sale.shipped +
                  " já expedidos.",
              ),
            )}
            submit={(id, v) => ship(api, sale.id, id, v)}
            done={done}
          />
          {sale.shipped === 0 && (
            <details>
              <summary>Cancelar venda antes da expedição</summary>
              <EntryForm
                command={"sales.cancel:" + sale.id}
                label="Confirmar cancelamento"
                fields={[date("Data do cancelamento", sale.date)]}
                check={notBefore("date", "do cancelamento", sale.date, "da venda")}
                submit={(_, v) => cancelSale(api, sale.id, v)}
                done={done}
              />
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
