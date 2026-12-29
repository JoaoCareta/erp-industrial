import React, { useId, useState } from "react";
import { toggledRight, type AccessModule, type Directory } from "../domain/administration";

export type EditorProps<T> = {
  directory: Directory;
  busy: boolean;
  onCancel: () => void;
  onSave: (data: T) => void;
};

export function EditorActions({
  busy,
  onCancel,
  label,
}: Readonly<{ busy: boolean; onCancel: () => void; label: string }>) {
  return (
    <div className="ua-tools">
      <button className="ua-primary" type="submit" disabled={busy} aria-busy={busy}>
        {busy ? "Salvando…" : label}
      </button>
      <button type="button" disabled={busy} onClick={onCancel}>
        Cancelar
      </button>
    </div>
  );
}

/** O limite do servidor para o nome do setor, da equipe e do perfil. */
const RECORD_NAME_MAX = 128;

/**
 * O que impede salvar o nome do setor, da equipe ou do perfil ([of] é "do setor", "da equipe"...): acima do limite,
 * avisado ao digitar e sem cortar (dia na fábrica, A1-02 e R1-01), ou, depois de tentar salvar ([tried]), em branco ou só
 * com espaços, dito pela tela e não pela bolha do navegador (terceiro dia, T1-03). O parâmetro do setor tem o próprio
 * limite [max] (Q1-01).
 */
export function nameProblem(name: string, of: string, tried = true, max = RECORD_NAME_MAX) {
  const length = name.trim().length;
  if (length > max) return `Use até ${max} caracteres no nome ${of} (tem ${length}).`;
  return tried && !length ? `Informe o nome ${of}.` : "";
}

/**
 * O nome da equipe ou do perfil fica inteiro no campo; o longo demais marca o campo desde a digitação, e o vazio depois de
 * tentar salvar ([tried]); quem salva confere [nameProblem] antes de enviar. A recusa do servidor ([naming]) também marca,
 * até o nome mudar.
 */
export function NameField({
  label,
  of,
  defaultValue = "",
  naming,
  tried,
}: Readonly<{
  label: string;
  of: string;
  defaultValue?: string;
  naming: { refused: boolean; edited: () => void };
  tried: boolean;
}>) {
  const [name, setName] = useState(defaultValue);
  const problem = nameProblem(name, of, tried);
  const problemId = useId();
  return (
    <div>
      <label>
        {label}
        <input
          name="name"
          defaultValue={defaultValue}
          aria-invalid={naming.refused || !!problem || undefined}
          aria-describedby={problem ? problemId : undefined}
          onChange={(e) => {
            setName(e.target.value);
            naming.edited();
          }}
        />
      </label>
      {problem && (
        <span id={problemId} className="ua-field-error" role="alert">
          {problem}
        </span>
      )}
    </div>
  );
}

/** Campos que o servidor recusou, a frase dele e como avisar que um deles mudou (dia na fábrica, A1-13). */
export type FieldRefusal = { fields: string[]; reason: string; edited: (field: string) => void };

/** A frase do servidor junto do campo [name] que ele recusou; o aviso da tela já a anuncia. */
export function RefusedReason({ refusal, name, id }: Readonly<{ refusal: FieldRefusal; name: string; id?: string }>) {
  if (!refusal.fields.includes(name)) return null;
  return (
    <span id={id} className="ua-field-error">
      {refusal.reason}
    </span>
  );
}

/**
 * Native validation with an announced message once the browser rejects the value. O campo que o servidor recusou também
 * fica marcado, com o motivo sob ele, até mudar.
 */
export function PersonField({
  label,
  help,
  error,
  refusal,
  ...input
}: Readonly<React.ComponentProps<"input"> & { label: string; help?: string; error: string; refusal: FieldRefusal }>) {
  const [invalid, setInvalid] = useState(false);
  const description = useId();
  const name = input.name ?? "";
  return (
    <div>
      <label>
        {label}
        <input
          {...input}
          aria-invalid={invalid || refusal.fields.includes(name) || undefined}
          aria-describedby={description}
          onInvalid={() => setInvalid(true)}
          onInput={(e) => {
            setInvalid(!e.currentTarget.validity.valid && invalid);
            refusal.edited(name);
          }}
        />
      </label>
      <div id={description}>
        {help && <small>{help}</small>}
        {invalid && (
          <span className="ua-field-error" role="alert">
            {error}
          </span>
        )}
        {!invalid && <RefusedReason refusal={refusal} name={name} />}
      </div>
    </div>
  );
}

/**
 * Direitos de uma equipe ou de um perfil: checkboxes por módulo dos [modules] que se concedem ali, com "Marcar todos" em
 * cada um. A ação ou o campo traz o Consultar do módulo junto, e desmarcar o Consultar tira as ações e os campos
 * ([toggledRight]).
 */
export function RightsPicker({
  modules,
  rights,
  change,
}: Readonly<{
  modules: AccessModule[];
  rights: string[];
  change: (rights: string[]) => void;
}>) {
  return (
    <>
      {modules.map((module) => {
        const keys = [...module.actions, ...module.fields].map((option) => option.key);
        const all = keys.every((key) => rights.includes(key));
        return (
          <details key={module.id}>
            <summary>
              {module.name} · {keys.filter((key) => rights.includes(key)).length}/{keys.length}
            </summary>
            <label className="ua-check ua-all">
              <input
                type="checkbox"
                checked={all}
                onChange={() =>
                  change(all ? rights.filter((key) => !keys.includes(key)) : [...new Set([...rights, ...keys])])
                }
              />
              {all ? "Desmarcar todos" : "Marcar todos"} · {module.name}
            </label>
            <div className="ua-checks">
              {[...module.actions, ...module.fields].map((option) => (
                <label key={option.key}>
                  <input
                    type="checkbox"
                    aria-label={module.name + " · " + option.label}
                    checked={rights.includes(option.key)}
                    onChange={() => change(toggledRight(module, rights, option.key))}
                  />
                  {option.label}
                </label>
              ))}
            </div>
          </details>
        );
      })}
    </>
  );
}
