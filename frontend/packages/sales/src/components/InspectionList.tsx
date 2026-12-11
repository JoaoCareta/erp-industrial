import React from "react";
import { counted } from "@erp/shared/domain/plural";
import { formatDate } from "@erp/shared/format/dates";
import { useApi } from "@erp/shared/session/PlantSession";
import { LastAction } from "@erp/shared/ui/EntryArea";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { reverseInspection, type Dispatch, type Inspection, type Sale } from "../api";
import { notBefore } from "../domain/refusals";
import { date, reason } from "./fields";

/** "25/11/2026 · 2 aproveitáveis · 0 avariados · Conferência", com a data do estorno quando houver. */
const described = (inspection: Inspection) =>
  [
    formatDate(inspection.date),
    counted(inspection.good, "aproveitável", "aproveitáveis"),
    counted(inspection.damaged, "avariado", "avariados"),
    inspection.reason,
    ...(inspection.reversedOn ? ["estornada em " + formatDate(inspection.reversedOn)] : []),
  ].join(" · ");

/**
 * As inspeções da remessa. A lançada errada é estornada: os kits aproveitáveis dela saem do estoque de acabados e a
 * remessa volta a aceitar inspeção (Dia na fábrica, A1-36). A estornada fica na lista com a data do estorno.
 */
export function InspectionList({
  sale,
  dispatch,
  done,
}: Readonly<{ sale: Sale; dispatch: Dispatch; done: () => void }>) {
  const api = useApi();
  if (!dispatch.inspections.length) return null;
  return (
    <LastAction>
      <ul aria-label="Inspeções da expedição">
        {dispatch.inspections.map((inspection) => (
          <li key={inspection.id}>
            <span>{described(inspection)}</span>
            {!inspection.reversedOn && (
              <details>
                <summary>Estornar inspeção</summary>
                <EntryForm
                  command={"sales.reverseInspection:" + sale.id + ":" + inspection.id}
                  label="Estornar inspeção"
                  fields={[
                    date("Data do estorno da inspeção", inspection.date),
                    reason("Motivo do estorno da inspeção"),
                  ]}
                  check={notBefore("date", "do estorno", inspection.date, "da inspeção")}
                  submit={(id, v) =>
                    reverseInspection(
                      api,
                      { saleId: sale.id, dispatchId: dispatch.id, inspectionId: inspection.id },
                      id,
                      v,
                    )
                  }
                  done={done}
                />
              </details>
            )}
          </li>
        ))}
      </ul>
    </LastAction>
  );
}
