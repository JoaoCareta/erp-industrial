import React from "react";
import { useApi } from "@erp/shared/session/PlantSession";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { recordMaintenance } from "../api";
import { maintenanceFields, type Machine } from "../domain/machines";

type Props = { machines: Machine[]; today: string; changed: () => void };

/** O `name` é o mesmo do cadastro (MachineForm): abrir um recolhe o outro, com o que foi digitado, e o amarelo é um só. */
export function RecordMaintenance({ machines, today, changed }: Readonly<Props>) {
  const api = useApi();
  return (
    <details name="machine-action" className="action-disclosure productivity-record">
      <summary>Registrar manutenção</summary>
      <p>
        O tempo parada sai das horas do setor. Se a máquina parou por mais de um dia, faça um registro para cada dia.
      </p>
      <EntryForm
        command="maintenance.record"
        label="Registrar manutenção"
        fields={(values) => maintenanceFields(machines, values.machine, today)}
        confirmation="Manutenção registrada. Ela entra no histórico e na conta quando o período da tela inclui a data dela."
        submit={(id, values) => recordMaintenance(api, id, values)}
        done={changed}
      />
    </details>
  );
}
