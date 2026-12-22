import React from "react";
import { counted } from "@erp/shared/domain/plural";
import { kits } from "@erp/shared/format/quantity";
import { useApi } from "@erp/shared/session/PlantSession";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { adjust, inspect, type Dispatch, type Sale } from "../api";
import { atMost, firstOf, notBefore, someReturned, withinAdjusted } from "../domain/refusals";
import { count, reason, useDateField } from "./fields";
import { InspectionList } from "./InspectionList";
import { useSalesAccess } from "./useSalesAccess";

/** "O estorno cabe até 3 unidades: 5 expedidas, 2 já estornadas." */
const adjustmentLimit = (dispatch: Dispatch) => (n: number) =>
  "O estorno cabe até " +
  kits(n) +
  ": " +
  counted(dispatch.quantity, "expedida", "expedidas") +
  ", " +
  counted(dispatch.adjusted, "já estornada", "já estornadas") +
  ".";

/**
 * Estorno comercial e inspeção física de uma remessa. A inspeção cabe só nos kits estornados ainda não inspecionados; sem
 * estorno, a tela diz o que fazer antes (Dia na fábrica, A1-36). A inspeção lançada errada é estornada na lista abaixo.
 * O amarelo é só da próxima ação da venda: a expedição enquanto há o que expedir, depois a inspeção. O estorno é vermelho.
 */
export function DispatchOperations({
  sale,
  dispatch,
  done,
}: Readonly<{ sale: Sale; dispatch: Dispatch; done: () => void }>) {
  const api = useApi();
  const { canSell, canInspect } = useSalesAccess();
  const ref = { saleId: sale.id, dispatchId: dispatch.id };
  const date = useDateField();
  const adjustable = dispatch.quantity - dispatch.adjusted;
  const shipsFirst = canSell && sale.status === "confirmed";
  return (
    <>
      <p>
        {counted(dispatch.quantity, "expedida", "expedidas")} · {counted(dispatch.adjusted, "estornada", "estornadas")}{" "}
        · {counted(dispatch.inspected, "inspecionada", "inspecionadas")}
      </p>
      {canSell && (
        <EntryArea key={"adjust:" + dispatch.id} open={adjustable > 0}>
          <details className="action-disclosure">
            <summary>Estorno comercial</summary>
            <div className="sale-danger">
              <EntryForm
                command={"sales.adjust:" + sale.id + ":" + dispatch.id}
                label="Reconhecer estorno"
                fields={[
                  date("Data do estorno", dispatch.date),
                  count("quantity", "Unidades estornadas", "1", adjustable),
                  reason("Motivo do estorno"),
                ]}
                check={firstOf(
                  notBefore("date", "do estorno", dispatch.date, "da expedição"),
                  atMost("quantity", adjustable, adjustmentLimit(dispatch)),
                )}
                submit={(id, v) => adjust(api, ref, id, v)}
                done={done}
              />
            </div>
          </details>
        </EntryArea>
      )}
      {canInspect && dispatch.adjusted === 0 && (
        <p>Nenhuma unidade foi estornada nesta expedição: reconheça o estorno comercial antes da inspeção física.</p>
      )}
      {canInspect && (
        <EntryArea key={"inspect:" + dispatch.id} open={dispatch.inspected < dispatch.adjusted}>
          <details className="action-disclosure">
            <summary>Inspeção física da devolução</summary>
            <div className={shipsFirst ? "sale-later" : undefined}>
              <EntryForm
                command={"sales.inspect:" + sale.id + ":" + dispatch.id}
                label="Registrar inspeção"
                fields={[
                  date("Data da inspeção", dispatch.date),
                  count("good", "Aproveitáveis"),
                  count("damaged", "Avariadas"),
                  reason("Motivo da inspeção"),
                ]}
                check={firstOf(
                  notBefore("date", "da inspeção", dispatch.date, "da expedição"),
                  someReturned,
                  withinAdjusted(dispatch.adjusted, dispatch.inspected),
                )}
                submit={(id, v) => inspect(api, ref, id, v)}
                done={done}
              />
            </div>
          </details>
        </EntryArea>
      )}
      {canInspect && <InspectionList key={"inspections:" + dispatch.id} sale={sale} dispatch={dispatch} done={done} />}
    </>
  );
}
