import React, { useRef, useState, type ReactNode } from "react";
import { isConflict } from "@erp/shared/api/http";
import { EntryArea } from "@erp/shared/ui/EntryArea";
import { EntryForm, type EntryField, type EntryValues } from "@erp/shared/ui/EntryForm";
import { ConfirmedAction } from "./ConfirmedAction";

/** O que o cadastro avisa: que mudou e, na exclusão, o texto que fica na lista, porque a linha sai da tela. */
export type Changes = { changed: () => void; excluded: (text: string) => void };

type RegisteredProps = {
  /** A chave do envio guardado, uma por cadastro. */
  command: string;
  /** No feminino: os textos ("Alteração da", "excluída") concordam com ele. */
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

/** O cadastro de uma lista, com a edição pela revisão (ADR 0043) e a exclusão no lugar; salvo, o formulário fecha e fica a confirmação. */
export function Registered(props: Readonly<RegisteredProps>) {
  const { command, kind, name, fields, revision, save, remove, children, changed, excluded } = props;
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
          command={command}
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
