import React, { useState } from "react";
import { counted } from "@erp/shared/domain/plural";
import { byName, useDebounced, usePagedRead } from "@erp/shared/reads/usePagedRead";
import { useApi } from "@erp/shared/session/PlantSession";
import { administrationPaths } from "../api";
import {
  grantableModules,
  offeredRights,
  profileName,
  toggledIds,
  type Directory,
  type PersonEntry,
  type Team,
  type TeamInput,
} from "../domain/administration";
import { EditorActions, RightsPicker, type EditorProps } from "./EditorParts";
import { formText } from "@erp/shared/ui/forms";

/** Integrantes escolhidos na lista paginada; quem está fora da página continua marcado. */
function MemberPicker({
  directory,
  members,
  change,
}: Readonly<{
  directory: Directory;
  members: string[];
  change: (members: string[]) => void;
}>) {
  const [search, setSearch] = useState("");
  const people = usePagedRead<PersonEntry>(useApi(), administrationPaths.people(useDebounced(search)), 0, byName);
  return (
    <fieldset className="ua-block">
      <legend>Integrantes · {counted(members.length, "pessoa", "pessoas")}</legend>
      <input
        type="search"
        aria-label="Buscar integrante"
        aria-invalid={people.refusal !== null || undefined}
        placeholder="Buscar por nome ou login"
        value={search}
        onChange={(e) => setSearch(e.target.value)}
      />
      {people.items === "error" && <output>Lista de pessoas indisponível.</output>}
      {people.items === null && <output>Consultando pessoas…</output>}
      {Array.isArray(people.items) && (
        <div className="ua-checks">
          {people.items.map((p) => (
            <label key={p.id}>
              <input
                type="checkbox"
                aria-label={p.name}
                checked={members.includes(p.id)}
                onChange={() => change(toggledIds(members, p.id))}
              />
              <span className="ua-member">
                {p.name}
                <small>{p.administrator ? "Administrador" : (profileName(directory, p) ?? "Sem perfil")}</small>
              </span>
            </label>
          ))}
        </div>
      )}
      {/* A busca recusada mostra só o motivo, no people.nav, e não uma lista vazia. */}
      {Array.isArray(people.items) && !people.items.length && people.refusal === null && (
        <p>Nenhuma pessoa encontrada.</p>
      )}
      {people.nav}
    </fieldset>
  );
}

export function TeamEditor({
  directory,
  team,
  busy,
  onSave,
  onCancel,
  naming,
}: Readonly<EditorProps<TeamInput> & { team?: Team; naming: { refused: boolean; edited: () => void } }>) {
  const [rights, setRights] = useState(team?.rights ?? []);
  const [members, setMembers] = useState(team?.memberIds ?? []);
  function submit(e: React.FormEvent<HTMLFormElement>) {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    // Dia na fábrica, A1-09: a equipe vale no setor dela; só vai ao servidor o que vale num setor.
    const granted = offeredRights(grantableModules(directory, true), rights);
    onSave({
      name: formText(data, "name").trim(),
      sectorId: formText(data, "sector"),
      rights: granted,
      memberIds: members,
    });
  }
  return (
    <form className="ua-form" onSubmit={submit}>
      <fieldset disabled={busy}>
        <legend>{team ? "Editar equipe" : "Criar equipe"}</legend>
        <div className="ua-grid">
          <label>
            {"Nome da equipe"}
            <input
              required
              name="name"
              pattern=".*\S.*"
              maxLength={128}
              defaultValue={team?.name}
              aria-invalid={naming.refused || undefined}
              onChange={naming.edited}
            />
          </label>
          <label>
            {"Setor"}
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
        <MemberPicker directory={directory} members={members} change={setMembers} />
        <section className="ua-block">
          <h3>Acessos da equipe</h3>
          <p className="ua-hint">
            Para o que cada pessoa pode fazer, prefira os perfis; a equipe indica principalmente o setor em que ela
            trabalha. Os acessos da equipe valem no setor dela: aparecem só os que valem num setor.
          </p>
          <RightsPicker modules={grantableModules(directory, true)} rights={rights} change={setRights} />
        </section>
      </fieldset>
      <EditorActions busy={busy} onCancel={onCancel} label="Salvar equipe" />
    </form>
  );
}
