import React, { useState, type ReactNode } from "react";
import { useApi } from "@erp/shared/session/PlantSession";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import { EntryForm, type EntryField, type EntryValues } from "@erp/shared/ui/EntryForm";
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
import { ConfirmedAction } from "./ConfirmedAction";

type RegisteredProps = {
  id: string;
  kind: "máquina" | "preventiva";
  /** O nome na lista; nos botões, diz a quem só ouve a tela de qual cadastro eles são. */
  name: string;
  fields: EntryField[];
  save: (values: EntryValues) => Promise<unknown>;
  remove: () => Promise<unknown>;
  /** O que a exclusão tira e o que ela mantém. */
  children: ReactNode;
  changed: () => void;
};

/** Um cadastro da lista, com a edição no lugar e a exclusão; salvo, o formulário fecha e fica a confirmação. */
function Registered({ id, kind, name, fields, save, remove, children, changed }: Readonly<RegisteredProps>) {
  const [editing, setEditing] = useState(false);
  const label = editing ? "Cancelar" : "Editar";
  return (
    <>
      <div className="row">
        <span>{name}</span>
        <button type="button" aria-label={label + " " + name} onClick={() => setEditing(!editing)}>
          {label}
        </button>
        <ConfirmedAction
          label="Excluir"
          of={name}
          title={"Excluir " + kind + "?"}
          confirm={"Excluir " + kind}
          cancel={"Manter " + kind}
          act={remove}
          done={changed}
        >
          {children}
        </ConfirmedAction>
      </div>
      <EntryArea open={editing}>
        <EntryForm
          command={"productivity.edit." + id}
          label={"Salvar " + kind}
          fields={fields}
          confirmation={"Alteração da " + kind + " salva."}
          submit={(_, values) => save(values)}
          done={() => {
            setEditing(false);
            changed();
          }}
        />
      </EntryArea>
    </>
  );
}

type PreventiveProps = { machine: Machine; preventive: Preventive; changed: () => void };

function RegisteredPreventive({ machine, preventive, changed }: Readonly<PreventiveProps>) {
  const api = useApi();
  return (
    <Registered
      id={preventive.id}
      kind="preventiva"
      name={preventiveName(preventive)}
      fields={preventiveFields(preventive)}
      save={(values) => savePreventive(api, machine.id, preventive.id, values)}
      remove={() => removePreventive(api, machine.id, preventive.id)}
      changed={changed}
    >
      {preventive.service} de {machine.name} sai das listas. As manutenções já registradas continuam no histórico.
    </Registered>
  );
}

type MachineProps = { machine: Machine; sectors: MachineBoard["sectors"]; changed: () => void };

function RegisteredMachine({ machine, sectors, changed }: Readonly<MachineProps>) {
  const api = useApi();
  return (
    <li>
      <Registered
        id={machine.id}
        kind="máquina"
        name={machineName(machine)}
        fields={machineFields(sectors, machine)}
        save={(values) => saveMachine(api, machine.id, values)}
        remove={() => removeMachine(api, machine.id)}
        changed={changed}
      >
        {machine.name} sai das listas com as preventivas. As manutenções já registradas continuam no histórico e na
        conta do setor.
      </Registered>
      {machine.preventives.length > 0 && (
        <ul>
          {machine.preventives.map((preventive) => (
            <li key={preventive.id}>
              <RegisteredPreventive machine={machine} preventive={preventive} changed={changed} />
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
  return (
    <details>
      <summary>Cadastrar máquina ou preventiva</summary>
      <EntryForm
        command="productivity.machine"
        label="Cadastrar máquina"
        fields={machineFields(sectors)}
        confirmation="Máquina cadastrada."
        submit={(id, values) => saveMachine(api, id, values)}
        done={changed}
      />
      {machines.length > 0 && (
        <>
          <EntryForm
            command="productivity.preventive"
            label="Cadastrar preventiva"
            fields={newPreventiveFields(machines)}
            confirmation="Preventiva cadastrada."
            submit={(id, { machine, ...values }) => savePreventive(api, String(machine), id, values)}
            done={changed}
          />
          <h3>Máquinas cadastradas</h3>
          <ul className="productivity-machines">
            {machines.map((machine) => (
              <RegisteredMachine key={machine.id} machine={machine} sectors={sectors} changed={changed} />
            ))}
          </ul>
        </>
      )}
    </details>
  );
}
