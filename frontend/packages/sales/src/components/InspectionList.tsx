import React, { useState } from "react";
import { counted } from "@erp/shared/domain/plural";
import { formatDate } from "@erp/shared/format/dates";
import { useApi } from "@erp/shared/session/PlantSession";
import { DataTable, type TableColumn } from "@erp/shared/ui/DataTable";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { reverseInspection, type Dispatch, type Inspection, type Sale } from "../api";
import { ConfirmedEntry } from "./ConfirmedEntry";
import { notBefore } from "../domain/refusals";
import { reason, useDateField } from "./fields";

const columns: TableColumn[] = [
  "Data",
  "Aproveitáveis",
  "Avariadas",
  { label: "Motivo", text: true },
  { label: "Situação", text: true },
];

/**
 * As inspeções da remessa. A lançada errada é estornada: os kits aproveitáveis dela saem do estoque de acabados e a
 * remessa volta a aceitar inspeção (Dia na fábrica, A1-36). A estornada fica na tabela com a data do estorno.
 */
export function InspectionList({
  sale,
  dispatch,
  done,
}: Readonly<{ sale: Sale; dispatch: Dispatch; done: () => void }>) {
  const [asked, setAsked] = useState("");
  if (!dispatch.inspections.length) return null;
  const inspection = dispatch.inspections.find((i) => i.id === asked && !i.reversedOn);
  return (
    <>
      <DataTable
        label="Inspeções da expedição"
        columns={columns}
        rows={dispatch.inspections.map((i) => ({
          id: i.id,
          voided: !!i.reversedOn,
          cells: [
            formatDate(i.date),
            i.good,
            i.damaged,
            i.reason,
            i.reversedOn ? (
              "Estornada em " + formatDate(i.reversedOn)
            ) : (
              <button
                key="reverse"
                type="button"
                className="danger"
                aria-expanded={asked === i.id}
                onClick={() => setAsked(asked === i.id ? "" : i.id)}
              >
                Estornar
              </button>
            ),
          ],
        }))}
      />
      {/* Estornada a inspeção, o formulário sai e a confirmação fica no lugar dele. */}
      <EntryArea key={asked} open={inspection !== undefined}>
        {inspection && <InspectionReversal sale={sale} dispatch={dispatch} inspection={inspection} done={done} />}
      </EntryArea>
    </>
  );
}

function InspectionReversal({
  sale,
  dispatch,
  inspection,
  done,
}: Readonly<{ sale: Sale; dispatch: Dispatch; inspection: Inspection; done: () => void }>) {
  const api = useApi();
  const date = useDateField();
  return (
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
        fields={[date("Data do estorno da inspeção", inspection.date), reason("Motivo do estorno da inspeção")]}
        check={notBefore("date", "do estorno", inspection.date, "da inspeção")}
        submit={(id, v) =>
          reverseInspection(api, { saleId: sale.id, dispatchId: dispatch.id, inspectionId: inspection.id }, id, v)
        }
        done={done}
      />
    </ConfirmedEntry>
  );
}
