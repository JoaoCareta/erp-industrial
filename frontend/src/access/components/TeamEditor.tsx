import React, { useState } from "react";
import { selectedIds, teamMembers, type Team, type TeamInput } from "../domain/administration";
import { EditorActions, type EditorProps } from "./EditorParts";

export function TeamEditor({ directory, team, busy, onSave, onCancel }: EditorProps<TeamInput> & { team?: Team }) {
  const [rights, setRights] = useState(team?.rights ?? []);
  const [members, setMembers] = useState(team ? teamMembers(directory, team.id).map((p) => p.id) : []);
  function submit(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    onSave({ name: String(data.get("name")).trim(), sectorId: String(data.get("sector")), rights, memberIds: members });
  }
  return (
    <form className="ua-form" onSubmit={submit}>
      <fieldset disabled={busy}>
        <legend>{team ? "Editar equipe" : "Criar equipe"}</legend>
        <div className="ua-grid">
          <label>
            Nome da equipe
            <input required name="name" pattern=".*\S.*" maxLength={64} defaultValue={team?.name} />
          </label>
          <label>
            Setor
            <select required name="sector" defaultValue={team?.sectorId ?? ""}>
              <option value="">Escolha um setor</option>
              {directory.sectors.map((s) => (
                <option key={s.id} value={s.id}>
                  {s.name}
                </option>
              ))}
            </select>
          </label>
        </div>
        <fieldset className="ua-block">
          <legend>Integrantes</legend>
          <div className="ua-checks">
            {directory.people.map((p) => (
              <label key={p.id}>
                <input
                  type="checkbox"
                  checked={members.includes(p.id)}
                  onChange={(e) => setMembers(selectedIds(members, p.id, e.target.checked))}
                />
                {p.name}
              </label>
            ))}
          </div>
          {!directory.people.length && <p>Nenhum usuário cadastrado.</p>}
        </fieldset>
        <section className="ua-block">
          <h3>Acessos da equipe</h3>
          {directory.modules
            .filter((module) => module.id !== "admin")
            .map((module) => (
              <details key={module.id}>
                <summary>{module.name}</summary>
                <div className="ua-checks">
                  {[...module.actions, ...module.fields].map((option) => (
                    <label key={option.key}>
                      <input
                        type="checkbox"
                        checked={rights.includes(option.key)}
                        onChange={(e) => setRights(selectedIds(rights, option.key, e.target.checked))}
                      />
                      {option.label}
                    </label>
                  ))}
                </div>
              </details>
            ))}
        </section>
      </fieldset>
      <EditorActions busy={busy} onCancel={onCancel} label="Salvar equipe" />
    </form>
  );
}
