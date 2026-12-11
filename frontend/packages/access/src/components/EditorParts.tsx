import React, { useId, useState } from "react";
import { toggledIds, type Directory } from "../domain/administration";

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
      <button className="ua-primary" type="submit" disabled={busy}>
        {busy ? "Salvando…" : label}
      </button>
      <button type="button" disabled={busy} onClick={onCancel}>
        Cancelar
      </button>
    </div>
  );
}

/** Campos que o servidor recusou e como avisar que um deles mudou (dia na fábrica, A1-13). */
export type FieldRefusal = { fields: string[]; edited: (field: string) => void };

/**
 * Native validation with an announced message once the browser rejects the value. O campo que o servidor recusou também
 * fica marcado, até mudar; o motivo está no aviso da tela.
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
      </div>
    </div>
  );
}

/**
 * Direitos de uma equipe ou de um perfil: checkboxes por módulo, com "Marcar todos" em cada um.
 */
export function RightsPicker({
  directory,
  rights,
  change,
}: Readonly<{
  directory: Directory;
  rights: string[];
  change: (rights: string[]) => void;
}>) {
  return (
    <>
      {directory.modules
        .filter((module) => module.id !== "admin")
        .map((module) => {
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
                      onChange={() => change(toggledIds(rights, option.key))}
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
