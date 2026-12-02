import React, { useState } from "react";
import { profileName, selectedIds, teamMembers, type Team, type TeamInput } from "../domain/administration";
import { EditorActions, RightsPicker, type EditorProps } from "./EditorParts";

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
            {!directory.sectors.length && <small>Cadastre o setor na tela de equipes, no bloco Setores.</small>}
          </label>
        </div>
        <fieldset className="ua-block">
          <legend>Integrantes</legend>
          <div className="ua-checks">
            {directory.people.map((p) => (
              <label key={p.id}>
                <input
                  type="checkbox"
                  aria-label={p.name}
                  checked={members.includes(p.id)}
                  onChange={(e) => setMembers(selectedIds(members, p.id, e.target.checked))}
                />
                <span className="ua-member">
                  {p.name}
                  <small>{p.administrator ? "Administrador" : (profileName(directory, p) ?? "Sem perfil")}</small>
                </span>
              </label>
            ))}
          </div>
          {!directory.people.length && <p>Nenhum usuário cadastrado.</p>}
        </fieldset>
        <section className="ua-block">
          <h3>Acessos da equipe</h3>
          <p className="ua-hint">
            Para o que cada pessoa pode fazer, prefira os perfis; a equipe indica principalmente o setor em que ela
            trabalha.
          </p>
          <RightsPicker directory={directory} rights={rights} change={setRights} />
        </section>
      </fieldset>
      <EditorActions busy={busy} onCancel={onCancel} label="Salvar equipe" />
    </form>
  );
}
