import React from "react";
import { useApi } from "@erp/shared/session/PlantSession";
import { EntryForm } from "@erp/shared/ui/EntryForm";
import { removeMachine, removePreventive, saveMachine, savePreventive } from "../api";
import {
  machineFields,
  machineName,
  newPreventiveFields,
  preventiveFields,
  preventiveName,
  type Machine,
  type MachineBoard,
  type Preventive,
} from "../domain/machines";
import { Registered, type Changes } from "./Registered";
import { useOutcome } from "./useOutcome";

type PreventiveProps = { machine: Machine; preventive: Preventive } & Changes;

function RegisteredPreventive({ machine, preventive, ...changes }: Readonly<PreventiveProps>) {
  const api = useApi();
  return (
    <Registered
      command={"productivity.edit." + preventive.id}
      kind="preventiva"
      name={preventiveName(preventive)}
      fields={preventiveFields(preventive)}
      revision={preventive.revision}
      save={(values) => savePreventive(api, machine.id, preventive.id, values)}
      remove={() => removePreventive(api, machine.id, preventive.id)}
      {...changes}
    >
      {preventive.service} de {machine.name} sai das listas. As manutenções já registradas continuam no histórico.
    </Registered>
  );
}

type MachineProps = { machine: Machine; sectors: MachineBoard["sectors"] } & Changes;

function RegisteredMachine({ machine, sectors, ...changes }: Readonly<MachineProps>) {
  const api = useApi();
  return (
    <li>
      <Registered
        command={"productivity.edit." + machine.id}
        kind="máquina"
        name={machineName(machine)}
        fields={machineFields(sectors, machine)}
        revision={machine.revision}
        save={(values) => saveMachine(api, machine.id, values)}
        remove={() => removeMachine(api, machine.id)}
        {...changes}
      >
        {machine.name} sai das listas com as preventivas. As manutenções já registradas continuam no histórico e na
        conta do setor.
      </Registered>
      {machine.preventives.length > 0 && (
        <ul>
          {machine.preventives.map((preventive) => (
            <li key={preventive.id}>
              <RegisteredPreventive machine={machine} preventive={preventive} {...changes} />
            </li>
          ))}
        </ul>
      )}
    </li>
  );
}

type Props = { machines: Machine[]; sectors: MachineBoard["sectors"]; changed: () => void };

/** O cadastro das máquinas e das preventivas, nos setores em que a pessoa cadastra ([sectors]). */
export function MachineForm({ machines, sectors, changed }: Readonly<Props>) {
  const api = useApi();
  const { title, announce, line } = useOutcome();
  return (
    <details name="machine-action" className="action-disclosure productivity-registry">
      <summary>Cadastrar máquina ou preventiva</summary>
      <EntryForm
        command="maintenance.machine"
        label="Cadastrar máquina"
        fields={machineFields(sectors)}
        confirmation="Máquina cadastrada."
        submit={(id, values) => saveMachine(api, id, values)}
        done={changed}
      />
      {machines.length > 0 && (
        <>
          <EntryForm
            command="maintenance.preventive"
            label="Cadastrar preventiva"
            fields={newPreventiveFields(machines)}
            confirmation="Preventiva cadastrada."
            submit={(id, { machine, ...values }) => savePreventive(api, String(machine), id, values)}
            done={changed}
          />
          <h3 ref={title} tabIndex={-1}>
            Máquinas cadastradas
          </h3>
        </>
      )}
      {line}
      {machines.length > 0 && (
        <ul className="productivity-machines">
          {machines.map((machine) => (
            <RegisteredMachine
              key={machine.id}
              machine={machine}
              sectors={sectors}
              changed={changed}
              excluded={announce}
            />
          ))}
        </ul>
      )}
    </details>
  );
}
