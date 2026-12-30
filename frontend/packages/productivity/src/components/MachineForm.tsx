import React, { useRef, useState, type ReactNode } from "react";
import { isConflict } from "@erp/shared/api/http";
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
import { useOutcome } from "./useOutcome";

/** O que o cadastro avisa: que mudou e, na exclusão, o texto que fica na lista, porque a linha sai da tela. */
type Changes = { changed: () => void; excluded: (text: string) => void };

type RegisteredProps = {
  id: string;
  kind: "máquina" | "preventiva";
  /** O nome na lista; nos botões, diz a quem só ouve a tela de qual cadastro eles são. */
  name: string;
  fields: EntryField[];
  /** A do cadastro na lista; a edição manda a de quando começou (ADR 0043). */
  revision: number;
  save: (values: EntryValues & { revision: number }) => Promise<unknown>;
  remove: () => Promise<unknown>;
  /** O que a exclusão tira e o que ela mantém. */
  children: ReactNode;
} & Changes;

/** Um cadastro da lista, com a edição no lugar e a exclusão; salvo, o formulário fecha e fica a confirmação. */
function Registered(props: Readonly<RegisteredProps>) {
  const { id, kind, name, fields, revision, save, remove, children, changed, excluded } = props;
  const [editing, setEditing] = useState(false);
  // A de quando a edição começou, mesmo com a lista relida no meio; vai junto do envio guardado, e o reenvio a repete.
  const [opened, setOpened] = useState(revision);
  // O formulário também avisa na recusa: só a alteração gravada o fecha e relê a lista, que poderia tirar da tela, com a linha, o
  // que foi digitado e o motivo.
  const saved = useRef(false);
  const toggle = useRef<HTMLButtonElement>(null);
  const label = editing ? "Cancelar" : "Editar";
  return (
    <>
      <div className="row">
        <span>{name}</span>
        <button
          ref={toggle}
          type="button"
          aria-label={label + " " + name}
          onClick={() => {
            setOpened(revision);
            setEditing(!editing);
          }}
        >
          {label}
        </button>
        <ConfirmedAction
          label="Excluir"
          of={name}
          title={"Excluir " + kind + "?"}
          confirm={"Excluir " + kind}
          cancel={"Manter " + kind}
          act={remove}
          done={() => {
            excluded(name + ": " + kind + " excluída.");
            changed();
          }}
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
          capture={(values) => ({ ...values, revision: String(opened) })}
          submit={async (_, values) => {
            saved.current = false;
            await save({ ...values, revision: Number(values.revision) }).catch((error: unknown) => {
              // Reabrir a edição parte da versão atual; a aberta continua como está.
              if (isConflict(error)) changed();
              throw error;
            });
            saved.current = true;
          }}
          done={() => {
            if (!saved.current) return;
            setEditing(false);
            toggle.current?.focus();
            changed();
          }}
        />
      </EntryArea>
    </>
  );
}

type PreventiveProps = { machine: Machine; preventive: Preventive } & Changes;

function RegisteredPreventive({ machine, preventive, ...changes }: Readonly<PreventiveProps>) {
  const api = useApi();
  return (
    <Registered
      id={preventive.id}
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
        id={machine.id}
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
