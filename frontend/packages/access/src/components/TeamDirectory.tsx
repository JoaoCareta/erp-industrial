import React from "react";
import { type Directory, type Team } from "../domain/administration";
import { scheduleSummary } from "../domain/schedule";
import { counted } from "@erp/shared/domain/plural";
import { SectorManager } from "./Sectors";
import type { Administration } from "./useAdministration";

/** Quem está na equipe, em ordem de nome: o cartão diz quem trabalha nela sem abrir "Editar equipe". */
const members = (team: Team) => [...team.memberNames].sort((a, b) => a.localeCompare(b, "pt-BR")).join(", ");

export function TeamDirectory({
  directory,
  edit,
  remove,
}: Readonly<{
  directory: Directory;
  edit: (t: Team) => void;
  remove: (t: Team) => void;
}>) {
  return (
    <div className="ua-cards">
      {directory.teams.map((team) => (
        <section className="ua-card" key={team.id}>
          <small>{directory.sectors.find((s) => s.id === team.sectorId)?.name}</small>
          <h3>{team.name}</h3>
          <p>
            {team.memberIds.length
              ? `${counted(team.memberIds.length, "pessoa", "pessoas")}: ${members(team)}`
              : "Sem integrantes"}
          </p>
          {scheduleSummary(team.schedule).map((line) => (
            <p key={line} className="ua-hours">
              {line}
            </p>
          ))}
          <div className="ua-tools">
            {directory.capabilities.includes("teams.write") && (
              <button onClick={() => edit(team)}>Editar equipe</button>
            )}
            {directory.capabilities.includes("teams.delete") && (
              <button className="ua-danger" onClick={() => remove(team)}>
                Excluir equipe
              </button>
            )}
          </div>
        </section>
      ))}
      {!directory.teams.length && <p>Nenhuma equipe cadastrada.</p>}
    </div>
  );
}

export function TeamsOverview({ directory, admin }: Readonly<{ directory: Directory; admin: Administration }>) {
  const pick = (next: "editTeam" | "deleteTeam") => (team: Team) => {
    admin.setTeam(team.id);
    admin.open(next);
  };
  return (
    <>
      <div className="ua-heading">
        <h2>Equipes da unidade</h2>
        <div className="ua-tools">
          <button onClick={() => admin.open("people")}>Voltar às pessoas</button>
          {directory.capabilities.includes("teams.write") && (
            <button className="ua-primary" onClick={() => admin.open("newTeam")}>
              Criar equipe
            </button>
          )}
        </div>
      </div>
      <TeamDirectory directory={directory} edit={pick("editTeam")} remove={pick("deleteTeam")} />
      <SectorManager directory={directory} admin={admin} />
    </>
  );
}
