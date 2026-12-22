import React from "react";
import { counted } from "@erp/shared/domain/plural";
import { formatDate } from "@erp/shared/format/dates";
import { useApi } from "@erp/shared/session/PlantSession";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { reverseInspection, type Dispatch, type Inspection, type Sale } from "../api";
import { ConfirmedEntry } from "./ConfirmedEntry";
import { notBefore } from "../domain/refusals";
import { reason, useDateField } from "./fields";

/** "25/11/2026 · 2 aproveitáveis · 0 avariadas · Conferência", com a data do estorno quando houver. */
const described = (inspection: Inspection) =>
  [
    formatDate(inspection.date),
    counted(inspection.good, "aproveitável", "aproveitáveis"),
    counted(inspection.damaged, "avariada", "avariadas"),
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
  const date = useDateField();
  if (!dispatch.inspections.length) return null;
  return (
    <ul aria-label="Inspeções da expedição">
      {dispatch.inspections.map((inspection) => (
        <li key={inspection.id}>
          <span>{described(inspection)}</span>
          {!inspection.reversedOn && (
            <details className="action-disclosure">
              <summary>Estornar inspeção</summary>
              <ConfirmedEntry
                danger
                title="Estornar inspeção?"
                effect={
                  counted(inspection.good, "unidade aproveitável sai", "unidades aproveitáveis saem") +
                  " do estoque de acabados, e a expedição volta a aceitar inspeção."
                }
                confirm="Confirmar estorno da inspeção"
                cancel="Manter inspeção"
              >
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
              </ConfirmedEntry>
            </details>
          )}
        </li>
      ))}
    </ul>
  );
}
