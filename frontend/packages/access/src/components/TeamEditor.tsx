import React, { useEffect, useRef, useState } from "react";
import { counted } from "@erp/shared/domain/plural";
import {
  grantableModules,
  offeredRights,
  profileName,
  toggledIds,
  type Directory,
  type Team,
  type TeamInput,
} from "../domain/administration";
import { EditorActions, nameProblem, NameField, RightsPicker, type EditorProps } from "./EditorParts";
import { ScheduleFields, useSchedule } from "./ScheduleFields";
import { usePeopleSearch } from "./usePeopleSearch";
import { stageName } from "@erp/shared/navigation/routes";
import { formText } from "@erp/shared/ui/forms";
import { goTo } from "@erp/shared/ui/goTo";
import { ReadError } from "@erp/shared/ui/ReadError";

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
  const { search, setSearch, list: people } = usePeopleSearch();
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
      {people.items === "error" && (
        <ReadError retry={people.reload} message="Não foi possível carregar a lista de pessoas." />
      )}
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

const TEAM = "da equipe";

/** O setor da equipe: sem escolha, depois de tentar salvar, a frase e o campo marcado (terceiro dia, Q1-02). */
function SectorField({
  directory,
  sector,
  problem,
  change,
}: Readonly<{ directory: Directory; sector: string; problem: string; change: (sector: string) => void }>) {
  return (
    <label>
      {"Setor"}
      <select
        name="sector"
        value={sector}
        aria-invalid={!!problem || undefined}
        onChange={(e) => change(e.target.value)}
      >
        <option value="">Escolha um setor</option>
        {directory.sectors.map((s) => (
          <option key={s.id} value={s.id}>
            {stageName(s.name)}
          </option>
        ))}
      </select>
      {!directory.sectors.length && <small>Cadastre o setor na aba Equipes e setores.</small>}
      {problem && (
        <small role="alert" className="ua-field-error">
          {problem}
        </small>
      )}
    </label>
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
  const [tries, setTries] = useState(0);
  const tried = tries > 0;
  const [sector, setSector] = useState(team?.sectorId ?? "");
  const schedule = useSchedule(team?.schedule, tried);
  const form = useRef<HTMLFormElement>(null);
  // "Salvar equipe" fica no fim da ficha: o primeiro campo recusado volta para a tela.
  useEffect(() => {
    if (tries) form.current?.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus();
  }, [tries]);
  const sectorProblem = tried && !sector ? "Escolha o setor da equipe." : "";
  function submit(e: React.SubmitEvent<HTMLFormElement>) {
    e.preventDefault();
    const data = new FormData(e.currentTarget);
    if (nameProblem(formText(data, "name"), TEAM) || !sector || schedule.refused) {
      setTries(tries + 1);
      return;
    }
    // Dia na fábrica, A1-09: a equipe vale no setor dela; só vai ao servidor o que vale num setor.
    const granted = offeredRights(grantableModules(directory, true), rights);
    onSave({
      name: formText(data, "name").trim(),
      sectorId: formText(data, "sector"),
      rights: granted,
      memberIds: members,
      schedule: schedule.input,
    });
  }
  return (
    <form ref={form} className="ua-form" noValidate onSubmit={submit}>
      <fieldset disabled={busy}>
        <legend tabIndex={-1} ref={goTo}>
          {team ? "Editar equipe" : "Criar equipe"}
        </legend>
        <div className="ua-grid">
          <NameField label="Nome da equipe" of={TEAM} defaultValue={team?.name} naming={naming} tried={tried} />
          <SectorField directory={directory} sector={sector} problem={sectorProblem} change={setSector} />
        </div>
        <ScheduleFields state={schedule} />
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
