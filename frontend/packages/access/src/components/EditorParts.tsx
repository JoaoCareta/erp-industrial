import React, { useId, useState } from "react";
import { inherited, isAllowed, setAllowed, toggledIds, type Directory, type Rule } from "../domain/administration";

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

/** Native validation with an announced message once the browser rejects the value. */
export function PersonField({
  label,
  help,
  error,
  ...input
}: Readonly<React.ComponentProps<"input"> & { label: string; help?: string; error: string }>) {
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

/**
 * Permissões por módulo em checkboxes. Já vêm marcadas as que as equipes e o perfil da pessoa concedem naquele escopo
 * ([inherited]: na unidade inteira, só o perfil da unidade); marcar ou desmarcar grava apenas a exceção em relação a
 * eles, no escopo de todos os setores ou de um setor.
 */
export function Rules({
  directory,
  rules,
  teamIds,
  profileId,
  change,
}: Readonly<{
  directory: Directory;
  rules: Rule[];
  teamIds: string[];
  profileId: string | null;
  change: (rules: Rule[]) => void;
}>) {
  const [sector, setSector] = useState("");
  const sectorId = sector || null;
  const base = (key: string) => inherited(directory, { teamIds, profileId, rules }, key, sectorId);
  const checked = (key: string) => isAllowed(rules, key, sectorId, base(key));
  const setAll = (keys: string[], value: boolean) =>
    change(keys.reduce((next, key) => setAllowed(next, { key, sectorId }, value, base(key)), rules));
  return (
    <section className="ua-block">
      <div className="ua-heading">
        <h3>Permissões por módulo</h3>
        <label>
          {"Aplicar aos registros de"}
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
      <p className="ua-hint">
        Vêm marcadas as permissões que o perfil e as equipes selecionadas concedem nos registros escolhidos; em todos os
        setores da unidade, só as do perfil da unidade inteira. Marque ou desmarque para ajustar só este usuário.
      </p>
      {directory.modules
        .filter((module) => module.id !== "admin")
        .map((module) => {
          const keys = [...module.actions, ...module.fields].map((option) => option.key);
          const all = keys.every(checked);
          const marked = keys.filter(checked).length;
          return (
            <details key={module.id} open={module.id === "board" || undefined}>
              <summary>
                {module.name} · {marked} de {keys.length} marcadas
              </summary>
              <label className="ua-check ua-all">
                <input type="checkbox" checked={all} onChange={() => setAll(keys, !all)} />
                {all ? "Desmarcar todos" : "Marcar todos"} · {module.name}
              </label>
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
                      <div className="ua-checks">
                        {options.map((option) => (
                          <label key={option.key}>
                            <input
                              type="checkbox"
                              aria-label={module.name + " · " + option.label}
                              checked={checked(option.key)}
                              onChange={(e) =>
                                change(
                                  setAllowed(rules, { key: option.key, sectorId }, e.target.checked, base(option.key)),
                                )
                              }
                            />
                            {option.label}
                          </label>
                        ))}
                      </div>
                    </fieldset>
                  ),
              )}
            </details>
          );
        })}
    </section>
  );
}
