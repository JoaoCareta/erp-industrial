import React, { useId, useState } from "react";
import { applyRule, type Directory, type Rule } from "../domain/administration";

export type EditorProps<T> = {
  directory: Directory;
  busy: boolean;
  onCancel: () => void;
  onSave: (data: T) => void;
};

export function EditorActions({ busy, onCancel, label }: { busy: boolean; onCancel: () => void; label: string }) {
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

/** Native validation with an announced message once the browser rejects the value. */
export function PersonField({
  label,
  help,
  error,
  ...input
}: React.ComponentProps<"input"> & { label: string; help?: string; error: string }) {
  const [invalid, setInvalid] = useState(false);
  const description = useId();
  return (
    <div>
      <label>
        {label}
        <input
          {...input}
          aria-invalid={invalid || undefined}
          aria-describedby={description}
          onInvalid={() => setInvalid(true)}
          onInput={(e) => setInvalid(!e.currentTarget.validity.valid && invalid)}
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

/** Allow/deny exceptions per module permission, scoped to all sectors or to one sector. */
export function Rules({
  directory,
  rules,
  change,
}: {
  directory: Directory;
  rules: Rule[];
  change: (rules: Rule[]) => void;
}) {
  const [sector, setSector] = useState("");
  const sectorId = sector || null;
  return (
    <section className="ua-block">
      <div className="ua-heading">
        <h3>Permissões por módulo</h3>
        <label>
          Aplicar aos registros de
          <select value={sector} onChange={(e) => setSector(e.target.value)}>
            <option value="">Todos os setores da unidade</option>
            {directory.sectors.map((s) => (
              <option key={s.id} value={s.id}>
                {s.name}
              </option>
            ))}
          </select>
        </label>
      </div>
      {directory.modules
        .filter((module) => module.id !== "admin")
        .map((module) => (
          <details key={module.id} open={module.id === "board" || undefined}>
            <summary>{module.name}</summary>
            {(
              [
                ["Ações", module.actions],
                ["Informações visíveis nesta tela", module.fields],
              ] as const
            ).map(
              ([heading, options]) =>
                options.length > 0 && (
                  <fieldset key={heading}>
                    <legend>{heading}</legend>
                    {options.map((option) => (
                      <label className="ua-rule" key={option.key}>
                        <span>{option.label}</span>
                        <select
                          aria-label={module.name + " · " + option.label}
                          value={
                            rules.find((rule) => rule.key === option.key && rule.sectorId === sectorId)?.decision ?? ""
                          }
                          onChange={(e) => change(applyRule(rules, option.key, sectorId, e.target.value))}
                        >
                          <option value="">Herdar</option>
                          <option value="allow">Permitir</option>
                          <option value="deny">Bloquear</option>
                        </select>
                      </label>
                    ))}
                  </fieldset>
                ),
            )}
          </details>
        ))}
    </section>
  );
}
