import React from "react";
import { teamMembers, type Directory, type Team } from "../domain/administration";

export function TeamDirectory({
  directory,
  edit,
  remove,
}: {
  directory: Directory;
  edit: (t: Team) => void;
  remove: (t: Team) => void;
}) {
  return (
    <div className="ua-cards">
      {directory.teams.map((team) => (
        <section className="ua-card" key={team.id}>
          <small>{directory.sectors.find((s) => s.id === team.sectorId)?.name}</small>
          <h3>{team.name}</h3>
          <p>
            {teamMembers(directory, team.id)
              .map((p) => p.name)
              .join(", ") || "Sem integrantes"}
          </p>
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
